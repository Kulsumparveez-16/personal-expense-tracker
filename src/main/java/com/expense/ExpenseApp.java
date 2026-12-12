package com.expense;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.Duration;
import java.util.*;

public final class ExpenseApp {
    private record Session(String user, String csrf, long expires) {}
    private static final Map<String, Session> sessions = new HashMap<>();
    private static final ArrayDeque<Long> authAttempts = new ArrayDeque<>();
    private static AccountStore accounts;
    private static String cookieName;
    private static final long SESSION_MS = 8 * 60 * 60 * 1000L;

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--healthcheck")) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/health"))
                .timeout(Duration.ofSeconds(3)).build();
            var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding());
            System.exit(response.statusCode() == 200 ? 0 : 1);
        }
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        Path oldFile = Path.of(System.getenv().getOrDefault("DATA_FILE", "data/expenses.tsv")).toAbsolutePath();
        accounts = new AccountStore(oldFile.getParent());
        cookieName = "expense_session_" + port;
        String host = System.getenv().getOrDefault("HOST", "127.0.0.1");
        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
        server.createContext("/", ExpenseApp::route);
        server.start();
        System.out.println("Expense Tracker started on port " + port);
    }
    private static void route(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath(), method = x.getRequestMethod();
        String host = x.getRequestHeaders().getFirst("Host");
        if (host == null || !host.matches("(?i)(localhost|127\\.0\\.0\\.1)(:[0-9]{1,5})?")) {
            send(x, 403, "text/plain", "Local demo only."); return;
        }
        if (path.equals("/health") && method.equals("GET")) {
            send(x, 200, "application/json", "{\"status\":\"UP\"}"); return;
        }
        String id = sessionId(x);
        Session session = sessions.get(id);
        if (session != null && session.expires() <= System.currentTimeMillis()) {
            sessions.remove(id); session = null;
        }
        if (method.equals("GET")) {
            switch (path) {
                case "/" -> { if (session == null) redirect(x, "/login"); else render(x, 200, page(session, "")); }
                case "/login", "/register", "/forgot" -> render(x, 200, authPage(path, ""));
                case "/delete-account" -> {
                    if (session == null) redirect(x, "/login");
                    else render(x, 200, deleteAccountPage(session, ""));
                }
                default -> send(x, 404, "text/plain", "Not found");
            }
            return;
        }
        if (!method.equals("POST")) { send(x, 405, "text/plain", "Method not allowed"); return; }
        if (!("http://" + host).equals(x.getRequestHeaders().getFirst("Origin"))) {
            send(x, 403, "text/plain", "Cross-origin request blocked"); return;
        }
        Map<String,String> form;
        try { form = form(x); } catch (IllegalArgumentException e) {
            send(x, 400, "text/plain", "Invalid form."); return;
        }
        if (Set.of("/login", "/register", "/forgot").contains(path)) {
            authenticate(x, path, form, id); return;
        }
        if (session == null) { redirect(x, "/login"); return; }
        if (!session.csrf().equals(form.get("csrf"))) {
            send(x, 403, "text/plain", "Invalid session form. Refresh the page."); return;
        }
        if (path.equals("/logout")) {
            sessions.remove(id); clearCookie(x); redirect(x, "/login"); return;
        }
        if (path.equals("/delete-account")) {
            if (!"DELETE".equals(form.get("confirmation"))) {
                render(x, 400, deleteAccountPage(session, "Type DELETE to confirm.")); return;
            }
            if (!allowAuthAttempt()) {
                render(x, 429, deleteAccountPage(session, "Too many attempts. Please wait one minute.")); return;
            }
            try {
                if (!accounts.deleteAccount(session.user(), form.get("password"))) {
                    render(x, 401, deleteAccountPage(session, "Incorrect password.")); return;
                }
                String deletedUser = session.user();
                sessions.values().removeIf(s -> s.user().equals(deletedUser));
                clearCookie(x);
                render(x, 200, authShell("Account deleted", "Your account and its saved expenses have been removed from this application.",
                    "<a class='button' href='/login'>Back to sign in</a>"));
            } catch (IOException e) {
                render(x, 500, deleteAccountPage(session, "Could not finish deleting the account. Please try again."));
            }
            return;
        }
        if (!path.equals("/expenses") && !path.equals("/delete")) {
            send(x, 404, "text/plain", "Not found"); return;
        }
        ExpenseStore store = accounts.expenses(session.user());
        try {
            if (path.equals("/expenses")) {
                store.add(ExpenseStore.validate(LocalDate.parse(form.getOrDefault("date", "")),
                    form.get("description"), form.get("category"), form.get("amount")));
            } else if (!store.delete(Integer.parseInt(form.getOrDefault("index", "-1")), form.get("revision"))) {
                render(x, 409, page(session, "Transaction list changed. Please choose the entry again.")); return;
            }
            redirect(x, "/");
        } catch (RuntimeException e) {
            render(x, 400, page(session, "Invalid expense or request. Check your information."));
        } catch (IOException e) {
            render(x, 500, page(session, "Could not save the change. Please try again."));
        }
    }
    private static Map<String,String> form(HttpExchange x) throws IOException {
        byte[] bytes = x.getRequestBody().readNBytes(4097);
        if (bytes.length > 4096) throw new IllegalArgumentException();
        Map<String,String> result = new HashMap<>();
        for (String pair : new String(bytes, StandardCharsets.UTF_8).split("&")) {
            String[] p = pair.split("=", 2);
            if (p.length == 2) result.put(URLDecoder.decode(p[0], StandardCharsets.UTF_8), URLDecoder.decode(p[1], StandardCharsets.UTF_8));
        }
        return result;
    }
    private static boolean allowAuthAttempt() {
        long now = System.currentTimeMillis();
        while (!authAttempts.isEmpty() && now - authAttempts.peekFirst() > 60_000) authAttempts.removeFirst();
        if (authAttempts.size() >= 20) return false;
        authAttempts.addLast(now);
        return true;
    }
    private static void authenticate(HttpExchange x, String path, Map<String,String> f, String oldId) throws IOException {
        long now = System.currentTimeMillis();
        if (!allowAuthAttempt()) { render(x, 429, authPage(path, "Too many attempts. Please wait one minute.")); return; }
        String username = f.get("username"), password = f.get("password");
        try {
            if (path.equals("/login")) {
                String name = accounts.authenticate(username, password);
                if (name == null) { render(x, 401, authPage(path, "Incorrect username or password.")); return; }
                sessions.remove(oldId);
                sessions.values().removeIf(s -> s.expires() <= now);
                if (sessions.size() >= 256) sessions.clear();
                String id = AccountStore.token();
                sessions.put(id, new Session(name, AccountStore.token(), now + SESSION_MS));
                x.getResponseHeaders().add("Set-Cookie", cookieName + "=" + id + "; Path=/; HttpOnly; SameSite=Strict; Max-Age=28800");
                redirect(x, "/"); return;
            }
            if (!Objects.equals(password, f.get("confirm"))) throw new IllegalArgumentException("Passwords do not match.");
            String recovery = path.equals("/register") ? accounts.register(username, password) : accounts.reset(username, f.get("recovery"), password);
            if (recovery == null) { render(x, 400, authPage(path, "Username or recovery code is incorrect.")); return; }
            if (path.equals("/forgot")) {
                sessions.values().removeIf(s -> s.user().equalsIgnoreCase(username));
                clearCookie(x);
            }
            render(x, 200, recoveryPage(recovery, path.equals("/register"))); 
        } catch (IllegalArgumentException e) { render(x, 400, authPage(path, e.getMessage())); }
        catch (IOException e) { render(x, 500, authPage(path, "Unable to save account. Please try again.")); }
    }
    private static String sessionId(HttpExchange x) {
        String cookies = x.getRequestHeaders().getFirst("Cookie");
        if (cookies != null) for (String part : cookies.split(";")) {
            String value = part.strip();
            if (value.startsWith(cookieName + "=")) return value.substring(cookieName.length()+1);
        }
        return "";
    }
    private static void clearCookie(HttpExchange x) {
        x.getResponseHeaders().add("Set-Cookie", cookieName + "=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0");
    }
    private static void redirect(HttpExchange x, String path) throws IOException {
        x.getResponseHeaders().set("Location", path);
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(303, -1); x.close();
    }
    private static void render(HttpExchange x, int status, String html) throws IOException {
        send(x, status, "text/html", html);
    }
    private static String csrf(Session session) {
        return "<input type='hidden' name='csrf' value='" + session.csrf() + "'>";
    }
    private static String authPage(String path, String message) {
        boolean register = path.equals("/register"), reset = path.equals("/forgot");
        String title = register ? "Create your account" : reset ? "Reset your password" : "Welcome back";
        String intro = register ? "A fresh start for your personal finances." : reset ? "Use the recovery code you saved at registration." : "Sign in to your personal expense dashboard.";
        String extra = reset ? "<label for='recovery'>Recovery code</label><input id='recovery' name='recovery' autocomplete='off' maxlength='100' required>" : "";
        String confirm = register || reset ? "<label for='confirm'>Confirm password</label><input id='confirm' name='confirm' type='password' autocomplete='new-password' minlength='12' maxlength='128' required><small>Use at least 12 characters.</small>" : "";
        String button = register ? "Create account" : reset ? "Reset password" : "Sign in";
        String links = register || reset ? "<a href='/login'>Back to sign in</a>" : "<div class='links'><a href='/register'>Create an account</a><a href='/forgot'>Forgot password?</a></div>";
        return authShell(title, intro,
            (message.isEmpty() ? "" : "<p class='alert'>" + escape(message) + "</p>") +
            "<form method='post' action='" + path + "'><label for='username'>Username</label><input id='username' name='username' autocomplete='username' maxlength='24' required>" +
            extra + "<label for='password'>" + (reset ? "New password" : "Password") + "</label><input id='password' name='password' type='password' maxlength='128' autocomplete='" +
            (register || reset ? "new-password" : "current-password") + "' required>" + confirm +
            "<button type='submit'>" + button + "</button></form>" + links);
    }
    private static String deleteAccountPage(Session session, String message) {
        return authShell("Delete your account", "You are signed in as " + session.user() + ".",
            "<p class='alert'>This permanently removes your account and all your saved expenses from this app. This cannot be undone.</p>" +
            (message.isEmpty() ? "" : "<p class='alert'>" + escape(message) + "</p>") +
            "<form method='post' action='/delete-account'>" + csrf(session) +
            "<label for='password'>Confirm your current password</label><input id='password' name='password' type='password' autocomplete='current-password' maxlength='128' required>" +
            "<label for='confirmation'>Type DELETE to confirm</label><input id='confirmation' name='confirmation' autocomplete='off' maxlength='6' required>" +
            "<button class='danger' type='submit'>Permanently delete account</button></form><a href='/'>Cancel and return to dashboard</a>");
    }
    private static String recoveryPage(String code, boolean register) {
        return authShell(register ? "Account created!" : "Password reset!",
            "Save your new recovery code somewhere private. It is shown only once.",
            "<p class='recovery'>" + escape(code) + "</p><p class='note'>Keep this code safe. Without it, a forgotten password cannot be recovered. A reset replaces the old code.</p><a class='button' href='/login'>Continue to sign in</a>");
    }
    private static String authShell(String title, String intro, String content) {
        return """
<!doctype html><html lang="en"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Personal Expense Tracker</title>
<style>
*{box-sizing:border-box}body{margin:0;background:#eef4f2;color:#172a2e;font:16px system-ui,sans-serif;min-height:100vh;display:grid;place-items:center;padding:24px}
.auth{width:min(940px,100%%);display:grid;grid-template-columns:1fr 1fr;background:white;border:1px solid #d5e4df;box-shadow:0 25px 75px #123d3b18;border-radius:24px;overflow:hidden}
.brand{display:flex;flex-direction:column;justify-content:center;background:linear-gradient(145deg,#123d3b,#1b7766);padding:48px;color:white}
.eyebrow{letter-spacing:.16em;font-size:12px;font-weight:700;color:#c5e9dd}.brand h1{font-size:38px;line-height:1.1;margin:16px 0}.brand p{color:#d8f3e9;line-height:1.65}.brand ul{padding-left:18px;line-height:2}
.formpanel{padding:40px;align-self:center}h2{font-size:28px;margin:0 0 8px}p{line-height:1.6}.intro,.note,small{color:#607775}label{display:block;font-size:13px;font-weight:700;margin:18px 0 7px}
input{width:100%%;border:1px solid #c7d7d2;border-radius:10px;padding:13px;font:inherit}input:focus{outline:2px solid #177664;outline-offset:2px}button,.button{display:block;background:#177664;color:white;border:0;border-radius:10px;padding:13px;text-align:center;width:100%%;font:inherit;font-weight:700;margin:22px 0 18px;cursor:pointer;text-decoration:none}button:hover,..logout{width:auto;padding:8px 16px;margin:12px 0 0;background:#ffffff;color:#123d3b}.logout:hover{background:#d8f3e9}button:hover{background:#11594c}
.danger{background:#a23f39}.danger:hover{background:#7e302c}a{color:#146658;font-weight:650}.links{display:flex;flex-wrap:wrap;gap:16px;justify-content:space-between;font-size:14px}.alert{background:#fff1ef;color:#963c35;padding:12px;border-radius:8px}.recovery{font-family:monospace;overflow-wrap:anywhere;background:#e9f3ef;padding:16px;border:1px dashed #177664;border-radius:8px;user-select:all}
@media(max-width:700px){.auth{grid-template-columns:1fr}.brand{padding:24px}.brand h1{font-size:28px}.brand ul{display:none}.formpanel{padding:24px}}
</style></head><body><main class="auth"><section class="brand"><div class="eyebrow">PERSONAL FINANCE • LOCAL DEMO</div><h1>Personal Expense Tracker</h1><p>Stay on top of your everyday spending, one expense at a time.</p><ul><li>Private account on this device</li><li>Track and manage expenses</li><li>See your category totals</li></ul></section><section class="formpanel"><h2>%s</h2><p class="intro">%s</p>%s</section></main></body></html>
""".formatted(escape(title), escape(intro), content);
    }
    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
    private static String page(Session session, String message) throws IOException {
        var snapshot = accounts.expenses(session.user()).snapshot();
        var items = snapshot.expenses();
        StringBuilder rows = new StringBuilder();
        for (int i = items.size()-1; i >= 0; i--) {
            var e = items.get(i);
            rows.append("<tr><td>").append(e.date()).append("</td><td>").append(escape(e.description()))
                .append("</td><td><span class='tag'>").append(escape(e.category()))
                .append("</span></td><td class='money'>₹ ").append(e.amount()).append("</td><td><form method='post' action='/delete' onsubmit=\"return confirm('Delete this expense?')\">")
                .append(csrf(session))
                .append("<input type='hidden' name='index' value='").append(i).append("'>")
                .append("<input type='hidden' name='revision' value='").append(snapshot.revision()).append("'>")
                .append("<button class='delete' type='submit'>Delete</button></form></td></tr>");
        }
        if (items.isEmpty()) rows.append("<tr><td colspan='5' class='empty'>No expenses yet. Add your first entry.</td></tr>");
        StringBuilder categories = new StringBuilder();
        ExpenseStore.byCategory(items).forEach((category, amount) -> categories.append("<div class='breakdown'><span>")
            .append(escape(category)).append("</span><b>₹ ").append(amount).append("</b></div>"));
        if (categories.length() == 0) categories.append("<p class='muted'>Your category totals appear here.</p>");
        StringBuilder options = new StringBuilder();
        ExpenseStore.CATEGORIES.forEach(c -> options.append("<option>").append(c).append("</option>"));
        return """
<!doctype html><html lang="en"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Personal Expense Tracker</title><style>
*{box-sizing:border-box}body{margin:0;background:#f2f5f7;color:#172a2e;font:16px system-ui,sans-serif}
header{background:#123d3b;color:white;padding:28px 24px}header div,main{max-width:1020px;margin:auto}
header h1{font-size:28px;margin:5px 0}header p{margin:0;color:#cee2db}main{padding:24px}
.stats{display:grid;grid-template-columns:1fr 1fr;gap:16px;margin-bottom:20px}.stat,.panel{background:white;border:1px solid #dbe5e5;border-radius:15px;padding:20px}
.stat span,.muted{color:#627577}.stat strong{display:block;font-size:30px;margin-top:8px;color:#145e53}
.grid{display:grid;grid-template-columns:1.15fr .85fr;gap:16px;margin-bottom:20px}h2{font-size:19px;margin:0 0 16px}
label{display:block;font-size:13px;font-weight:650;margin:12px 0 5px}input,select{display:block;width:100%%;padding:11px;border:1px solid #cbd6d6;border-radius:8px;font:inherit;background:#fff;color:#172a2e}
button{width:100%%;border:0;background:#177664;color:white;border-radius:9px;padding:12px;font-weight:700;font-size:15px;margin-top:16px;cursor:pointer}
.logout{width:auto;padding:8px 16px;margin:12px 0 0;background:#ffffff;color:#123d3b}.logout:hover{background:#d8f3e9}button:hover{background:#11594c}.delete{background:#a23f39;width:auto;padding:7px 12px;margin:0;font-size:13px}.delete:hover{background:#7e302c}.breakdown{display:flex;justify-content:space-between;padding:13px 0;border-bottom:1px solid #edf1f1}
table{border-collapse:collapse;width:100%%;font-size:14px;text-align:left}th{color:#627577;font-size:12px;text-transform:uppercase;letter-spacing:.06em}td,th{padding:12px 8px;border-bottom:1px solid #edf1f1}.tag{background:#e4f2ed;color:#145e53;padding:4px 8px;border-radius:12px}.money{font-weight:700;white-space:nowrap}.empty{text-align:center;color:#627577}.alert{padding:10px;border-radius:8px;background:#fff0ef;color:#973b35}.table-wrap{overflow-x:auto}
.account-actions{display:flex;gap:12px;flex-wrap:wrap;align-items:center}.delete-account{display:inline-block;color:white;border:1px solid #f6b4ad;border-radius:9px;padding:8px 16px;margin:12px 0 0;text-decoration:none;font-size:14px;font-weight:650}.delete-account:hover{background:#a23f39}footer{color:#627577;text-align:center;font-size:12px;padding:0 0 24px}
@media(max-width:650px){.grid{grid-template-columns:1fr}main{padding:14px}.stat strong{font-size:23px}}
</style></head><body><header><div><p>PERSONAL FINANCE • DEMO</p><h1>Personal Expense Tracker</h1><p>Welcome, %s · Record expenses and see where your money goes.</p><div class="account-actions"><form action="/logout" method="post">%s<button class="logout" type="submit">Log out</button></form><a class="delete-account" href="/delete-account">Delete account</a></div></div></header>
<main><section class="stats"><div class="stat"><span>Total expenses</span><strong>₹ %s</strong></div><div class="stat"><span>Transactions</span><strong>%s</strong></div></section>
<section class="grid"><div class="panel"><h2>Add an expense</h2>%s<form method="post" action="/expenses">%s
<label for="description">Description</label><input id="description" name="description" maxlength="100" placeholder="e.g. Bus ticket" required>
<label for="amount">Amount (₹)</label><input id="amount" name="amount" type="number" min="0.01" max="9999999.99" step="0.01" required>
<label for="category">Category</label><select id="category" name="category">%s</select>
<label for="date">Date</label><input id="date" name="date" type="date" value="%s" required>
<button type="submit">Add expense</button></form></div><div class="panel"><h2>Category summary</h2>%s</div></section>
<section class="panel"><h2>Recent transactions</h2><div class="table-wrap"><table><thead><tr><th>Date</th><th>Description</th><th>Category</th><th>Amount</th><th>Action</th></tr></thead><tbody>%s</tbody></table></div></section>
</main><footer>Java • Maven • Jenkins • Docker | Local classroom demo</footer></body></html>
""".formatted(escape(session.user()), csrf(session), ExpenseStore.total(items), items.size(), message.isEmpty() ? "" : "<p class='alert'>"+escape(message)+"</p>",
            csrf(session), options, LocalDate.now(), categories, rows);
    }
    private static void send(HttpExchange x, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", contentType+"; charset=utf-8");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.getResponseHeaders().set("X-Frame-Options", "DENY");
        x.getResponseHeaders().set("Referrer-Policy", "same-origin");
        x.sendResponseHeaders(status, bytes.length);
        try (var out = x.getResponseBody()) { out.write(bytes); }
    }
}
