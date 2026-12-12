package com.expense;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

public final class ExpenseStore {
    public static final List<String> CATEGORIES = List.of("Food", "Travel", "Shopping", "Education", "Other");
    public record Expense(LocalDate date, String description, String category, BigDecimal amount) {}
    private final Path file;
    private final List<Expense> expenses = new ArrayList<>();
    private String revision = UUID.randomUUID().toString();
    public record Snapshot(List<Expense> expenses, String revision) {}

    public ExpenseStore(Path file) throws IOException {
        this.file = file;
        if (Files.exists(file)) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                String[] p = line.split("\\t", -1);
                if (p.length != 4) throw new IOException("Invalid expense data");
                expenses.add(validate(LocalDate.parse(p[0]),
                    new String(Base64.getDecoder().decode(p[1]), StandardCharsets.UTF_8),
                    p[2], p[3]));
            }
        }
    }

    public static Expense validate(LocalDate date, String description, String category, String rawAmount) {
        if (date == null || description == null || category == null || rawAmount == null)
            throw new IllegalArgumentException("Complete every field.");
        description = description.strip();
        if (description.isEmpty() || description.length() > 100)
            throw new IllegalArgumentException("Description must have 1–100 characters.");
        if (!CATEGORIES.contains(category)) throw new IllegalArgumentException("Choose a valid category.");
        if (!rawAmount.matches("[0-9]{1,7}(\\.[0-9]{1,2})?"))
            throw new IllegalArgumentException("Enter a valid amount with at most two decimal places.");
        BigDecimal amount = new BigDecimal(rawAmount).setScale(2, RoundingMode.UNNECESSARY);
        if (amount.signum() <= 0) throw new IllegalArgumentException("Amount must be positive.");
        return new Expense(date, description, category, amount);
    }

    public synchronized void add(Expense expense) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        String encoded = Base64.getEncoder().encodeToString(expense.description().getBytes(StandardCharsets.UTF_8));
        String line = expense.date() + "\t" + encoded + "\t" + expense.category() + "\t" + expense.amount() + "\n";
        Files.writeString(file, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        expenses.add(expense);
        revision = UUID.randomUUID().toString();
    }

    public synchronized Snapshot snapshot() { return new Snapshot(List.copyOf(expenses), revision); }

    public synchronized boolean delete(int index, String expectedRevision) throws IOException {
        if (!revision.equals(expectedRevision) || index < 0 || index >= expenses.size()) return false;
        var remaining = new ArrayList<>(expenses);
        remaining.remove(index);
        StringBuilder content = new StringBuilder();
        for (var e : remaining) {
            String encoded = Base64.getEncoder().encodeToString(e.description().getBytes(StandardCharsets.UTF_8));
            content.append(e.date()).append("\t").append(encoded).append("\t")
                .append(e.category()).append("\t").append(e.amount()).append("\n");
        }
        Path target = file.toAbsolutePath();
        Path temporary = Files.createTempFile(target.getParent(), "expenses-", ".tmp");
        try {
            Files.writeString(temporary, content.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        expenses.clear();
        expenses.addAll(remaining);
        revision = UUID.randomUUID().toString();
        return true;
    }

    public synchronized List<Expense> all() { return List.copyOf(expenses); }
    public static BigDecimal total(List<Expense> expenses) {
        return expenses.stream().map(Expense::amount).reduce(new BigDecimal("0.00"), BigDecimal::add);
    }
    public static Map<String, BigDecimal> byCategory(List<Expense> expenses) {
        return expenses.stream().collect(Collectors.groupingBy(Expense::category,
            TreeMap::new, Collectors.reducing(new BigDecimal("0.00"), Expense::amount, BigDecimal::add)));
    }
}
