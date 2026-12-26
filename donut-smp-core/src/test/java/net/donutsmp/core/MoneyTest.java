package net.donutsmp.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.donutsmp.core.config.Messages;
import net.donutsmp.core.economy.EconomyService;
import org.junit.jupiter.api.Test;

class MoneyTest {
    @Test
    void formatsExactMoney() {
        assertEquals("$0.00", Messages.money(0));
        assertEquals("$1.05", Messages.money(105));
        assertEquals("$1,250.50", Messages.money(125_050));
        assertEquals("-$2.50", Messages.money(-250));
    }

    @Test
    void formatsCompactMoney() {
        assertEquals("$500.00", Messages.moneyCompact(50_000));
        assertEquals("$1.2K", Messages.moneyCompact(120_000));
        assertEquals("$4.5M", Messages.moneyCompact(450_000_000));
        assertEquals("$3B", Messages.moneyCompact(300_000_000_000L));
        assertEquals("$2T", Messages.moneyCompact(200_000_000_000_000L));
    }

    @Test
    void parsesMoneyInputs() {
        assertEquals(125_050, Messages.parseMoney("$1,250.50"));
        assertEquals(100_000, Messages.parseMoney("1000"));
        assertEquals(150_000, Messages.parseMoney("1.5k"));
        assertEquals(200_000_000, Messages.parseMoney("2M"));
        assertEquals(50, Messages.parseMoney("0.5"));
        assertThrows(IllegalArgumentException.class, () -> Messages.parseMoney("abc"));
        assertThrows(IllegalArgumentException.class, () -> Messages.parseMoney(""));
        assertThrows(IllegalArgumentException.class, () -> Messages.parseMoney(null));
    }

    @Test
    void parsesWholeNumbers() {
        assertEquals(1000, Messages.parseWhole("1,000"));
        assertEquals(42, Messages.parseWhole("42"));
        assertThrows(IllegalArgumentException.class, () -> Messages.parseWhole("4.2"));
    }

    @Test
    void dollarsToCentsRoundsHalfUp() {
        assertEquals(1050, Messages.dollarsToCents(10.5));
        assertEquals(1, Messages.dollarsToCents(0.005));
        assertEquals(0, Messages.dollarsToCents(0.004));
    }

    @Test
    void payConfirmationThreshold() {
        // 25% of $1,000.00 = $250.00 — confirmation only when strictly above.
        assertFalse(EconomyService.needsConfirmation(25_000, 100_000, 25));
        assertTrue(EconomyService.needsConfirmation(25_001, 100_000, 25));
        assertTrue(EconomyService.needsConfirmation(50_000, 100_000, 25));
        assertFalse(EconomyService.needsConfirmation(1, 0, 25));
    }
}
