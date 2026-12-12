package com.expense;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ExpenseStoreTest {
    @TempDir Path temp;
    private ExpenseStore.Expense expense(String category, String amount) {
        return ExpenseStore.validate(LocalDate.of(2026, 1, 1), "Demo", category, amount);
    }
    @Test void calculatesTotal() {
        assertEquals(new BigDecimal("100.50"), ExpenseStore.total(List.of(expense("Food", "50.25"), expense("Travel", "50.25"))));
    }
    @Test void groupsByCategory() {
        var totals = ExpenseStore.byCategory(List.of(expense("Food", "30"), expense("Food", "20"), expense("Travel", "12")));
        assertEquals(new BigDecimal("50.00"), totals.get("Food"));
        assertEquals(new BigDecimal("12.00"), totals.get("Travel"));
    }
    @Test void rejectsInvalidAmounts() {
        for (String amount : List.of("0", "-10", "abc", "1.234"))
            assertThrows(IllegalArgumentException.class, () -> expense("Food", amount));
    }
    @Test void rejectsInvalidCategory() {
        assertThrows(IllegalArgumentException.class, () -> expense("Invalid", "20"));
    }
    @Test void savesAndReloadsExpenses() throws Exception {
        Path file = temp.resolve("expenses.tsv");
        var store = new ExpenseStore(file);
        store.add(expense("Food", "20"));
        assertEquals(new BigDecimal("20.00"), ExpenseStore.total(new ExpenseStore(file).all()));
    }
    @Test void deletesSelectedExpenseAndPersists() throws Exception {
        Path file = temp.resolve("expenses.tsv");
        var store = new ExpenseStore(file);
        store.add(expense("Food", "20"));
        store.add(expense("Travel", "30"));
        var snapshot = store.snapshot();
        assertTrue(store.delete(0, snapshot.revision()));
        assertFalse(store.delete(0, snapshot.revision()));
        assertEquals(new BigDecimal("30.00"), ExpenseStore.total(store.all()));
        assertEquals(store.all(), new ExpenseStore(file).all());
    }
    @Test void escapesUserInput() {
        assertEquals("&lt;script&gt;", ExpenseApp.escape("<script>"));
    }
    @Test void rejectsEmptyDescription() {
        assertThrows(IllegalArgumentException.class, () ->
                     ExpenseStore.validate(
                         LocalDate.now(), "", "Food", "100"));
    }
}
