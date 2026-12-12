package com.expense;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

class AccountStoreTest {
    @TempDir Path temp;
    @Test void registrationLoginAndRecovery() throws Exception {
        var accounts = new AccountStore(temp);
        String recovery = accounts.register("Alice", "original password 2026");
        assertEquals("alice", accounts.authenticate("ALICE", "original password 2026"));
        assertNull(accounts.authenticate("alice", "wrong password"));
        assertThrows(IllegalArgumentException.class, () -> accounts.register("Alice", "another password 2026"));
        String disk = Files.readString(temp.resolve("accounts/alice.properties"));
        assertFalse(disk.contains("original password 2026"));
        assertFalse(disk.contains(recovery));
        assertNull(accounts.reset("alice", "invalid", "replacement password 2026"));
        String nextCode = accounts.reset("alice", recovery, "replacement password 2026");
        assertNotNull(nextCode);
        assertNotEquals(recovery, nextCode);
        assertNull(accounts.reset("alice", recovery, "yet another password 2026"));
        assertNull(accounts.authenticate("alice", "original password 2026"));
        assertEquals("alice", new AccountStore(temp).authenticate("alice", "replacement password 2026"));
    }
    @Test void separateAccountsHaveSeparateExpenseRecords() throws Exception {
        var accounts = new AccountStore(temp);
        accounts.register("alice", "alice test password");
        accounts.register("bob", "bob test password");
        accounts.expenses("alice").add(ExpenseStore.validate(LocalDate.now(), "Bus", "Travel", "20"));
        assertEquals(1, accounts.expenses("alice").all().size());
        assertTrue(accounts.expenses("bob").all().isEmpty());
        assertEquals(1, new AccountStore(temp).expenses("alice").all().size());
        assertThrows(IllegalArgumentException.class, () -> accounts.register("../unsafe", "long enough password"));
    }
}
