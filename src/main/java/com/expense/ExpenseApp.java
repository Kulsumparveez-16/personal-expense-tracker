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
    private static ExpenseStore store;
    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--healthcheck")) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/health"))
                .timeout(Duration.ofSeconds(3)).build();
            var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding());
            System.exit(response.statusCode() == 200 ? 0 : 1);
        }
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        store = new ExpenseStore(Path.of(System.getenv().getOrDefault("DATA_FILE", "data/expenses.tsv")));
        String host = System.getenv().getOrDefault("HOST", "127.0.0.1");
        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
        server.createContext("/health", x -> send(x, 200, "application/json", "{\"status\":\"UP\"}"));
        server.createContext("/expenses", ExpenseApp::addExpense);
        server.createContext("/delete", ExpenseApp::deleteExpense);
        server.createContext("/", x -> {
            if (!x.getRequestURI().getPath().equals("/")) { send(x, 404, "text/plain", "Not found"); return; }
            if (!x.getRequestMethod().equals("GET")) { send(x, 405, "text/plain", "Method not allowed"); return; }
            send(x, 200, "text/html", page(""));
        });
        server.start();
        System.out.println("Expense Tracker started on port " + port);
    }
    private static void addExpense(HttpExchange x) throws IOException {
        if (!x.getRequestMethod().equals("POST")) { send(x, 405, "text/plain", "Method not allowed"); return; }
        String origin = x.getRequestHeaders().getFirst("Origin");
        String host = x.getRequestHeaders().getFirst("Host");
        if (origin != null && !origin.equals("http://" + host)) {
            send(x, 403, "text/plain", "Cross-origin request blocked"); return;
        }
        try {
            byte[] bytes = x.getRequestBody().readNBytes(4097);
            if (bytes.length > 4096) { send(x, 413, "text/plain", "Request too large"); return; }
            Map<String,String> form = new HashMap<>();
            for (String pair : new String(bytes, StandardCharsets.UTF_8).split("&")) {
                String[] parts = pair.split("=", 2);
                if (parts.length == 2) form.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
            }
            store.add(ExpenseStore.validate(LocalDate.parse(form.getOrDefault("date", "")),
                form.get("description"), form.get("category"), form.get("amount")));
            x.getResponseHeaders().set("Location", "/");
            x.sendResponseHeaders(303, -1);
            x.close();
        } catch (RuntimeException e) {
            send(x, 400, "text/html", page("Invalid expense. Check all the fields and try again."));
        } catch (IOException e) {
            send(x, 500, "text/html", page("Could not save the expense. Please try again."));
        }
    }
    private static void deleteExpense(HttpExchange x) throws IOException {
        if (!x.getRequestMethod().equals("POST")) { send(x, 405, "text/plain", "Method not allowed"); return; }
        String origin = x.getRequestHeaders().getFirst("Origin");
        String host = x.getRequestHeaders().getFirst("Host");
        if (origin != null && !origin.equals("http://" + host)) {
            send(x, 403, "text/plain", "Cross-origin request blocked"); return;
        }
        try {
            byte[] bytes = x.getRequestBody().readNBytes(4097);
            if (bytes.length > 4096) { send(x, 413, "text/plain", "Request too large"); return; }
            Map<String,String> form = new HashMap<>();
            for (String pair : new String(bytes, StandardCharsets.UTF_8).split("&")) {
                String[] parts = pair.split("=", 2);
                if (parts.length == 2) form.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
            }
            if (!store.delete(Integer.parseInt(form.getOrDefault("index", "-1")), form.get("revision"))) {
                send(x, 409, "text/html", page("Transaction list changed. Please choose the entry again.")); return;
            }
            x.getResponseHeaders().set("Location", "/");
            x.sendResponseHeaders(303, -1);
            x.close();
        } catch (RuntimeException e) {
            send(x, 400, "text/html", page("Invalid deletion request."));
        } catch (IOException e) {
            send(x, 500, "text/html", page("Could not remove the expense. Please try again."));
        }
    }
    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
    private static String page(String message) {
        var snapshot = store.snapshot();
        var items = snapshot.expenses();
        StringBuilder rows = new StringBuilder();
        for (int i = items.size()-1; i >= 0; i--) {
            var e = items.get(i);
            rows.append("<tr><td>").append(e.date()).append("</td><td>").append(escape(e.description()))
                .append("</td><td><span class='tag'>").append(escape(e.category()))
                .append("</span></td><td class='money'>₹ ").append(e.amount()).append("</td><td><form method='post' action='/delete' onsubmit=\"return confirm('Delete this expense?')\">")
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
button:hover{background:#11594c}.delete{background:#a23f39;width:auto;padding:7px 12px;margin:0;font-size:13px}.delete:hover{background:#7e302c}.breakdown{display:flex;justify-content:space-between;padding:13px 0;border-bottom:1px solid #edf1f1}
table{border-collapse:collapse;width:100%%;font-size:14px;text-align:left}th{color:#627577;font-size:12px;text-transform:uppercase;letter-spacing:.06em}td,th{padding:12px 8px;border-bottom:1px solid #edf1f1}.tag{background:#e4f2ed;color:#145e53;padding:4px 8px;border-radius:12px}.money{font-weight:700;white-space:nowrap}.empty{text-align:center;color:#627577}.alert{padding:10px;border-radius:8px;background:#fff0ef;color:#973b35}.table-wrap{overflow-x:auto}
footer{color:#627577;text-align:center;font-size:12px;padding:0 0 24px}
@media(max-width:650px){.grid{grid-template-columns:1fr}main{padding:14px}.stat strong{font-size:23px}}
</style></head><body><header><div><p>PERSONAL FINANCE • DEMO</p><h1>Personal Expense Tracker</h1><p>Record expenses and see where your money goes.</p></div></header>
<main><section class="stats"><div class="stat"><span>Total expenses</span><strong>₹ %s</strong></div><div class="stat"><span>Transactions</span><strong>%s</strong></div></section>
<section class="grid"><div class="panel"><h2>Add an expense</h2>%s<form method="post" action="/expenses">
<label for="description">Description</label><input id="description" name="description" maxlength="100" placeholder="e.g. Bus ticket" required>
<label for="amount">Amount (₹)</label><input id="amount" name="amount" type="number" min="0.01" max="9999999.99" step="0.01" required>
<label for="category">Category</label><select id="category" name="category">%s</select>
<label for="date">Date</label><input id="date" name="date" type="date" value="%s" required>
<button type="submit">Add expense</button></form></div><div class="panel"><h2>Category summary</h2>%s</div></section>
<section class="panel"><h2>Recent transactions</h2><div class="table-wrap"><table><thead><tr><th>Date</th><th>Description</th><th>Category</th><th>Amount</th><th>Action</th></tr></thead><tbody>%s</tbody></table></div></section>
</main><footer>Java • Maven • Jenkins • Docker | Local classroom demo</footer></body></html>
""".formatted(ExpenseStore.total(items), items.size(), message.isEmpty() ? "" : "<p class='alert'>"+escape(message)+"</p>",
            options, LocalDate.now(), categories, rows);
    }
    private static void send(HttpExchange x, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", contentType+"; charset=utf-8");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(status, bytes.length);
        try (var out = x.getResponseBody()) { out.write(bytes); }
    }
}
