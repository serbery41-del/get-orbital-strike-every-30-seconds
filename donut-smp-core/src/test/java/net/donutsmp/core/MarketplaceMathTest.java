package net.donutsmp.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.donutsmp.core.ah.AuctionService;
import net.donutsmp.core.orders.OrderService;
import net.donutsmp.core.shop.ShopService;
import org.junit.jupiter.api.Test;

class MarketplaceMathTest {
    @Test
    void shopTotalsMultiplyExactly() {
        assertEquals(0, ShopService.totalCents(500, 0));
        assertEquals(32_000, ShopService.totalCents(500, 64));
        assertThrows(ArithmeticException.class, () -> ShopService.totalCents(Long.MAX_VALUE, 2));
    }

    @Test
    void orderEscrowAndPayout() {
        assertEquals(1_000_000, OrderService.escrowTotal(1000, 1000));
        assertEquals(102_400, OrderService.payout(160, 640));
        assertThrows(ArithmeticException.class, () -> OrderService.escrowTotal(Long.MAX_VALUE, 2));
    }

    @Test
    void auctionCategories() {
        // The Material enum needs a bootstrapped server registry, so the pure
        // name-based classifier is what gets unit-tested here (STONE/ENDER_PEARL
        // fall through to the isBlock/isEdible checks in categoryOf).
        assertEquals("shulker", AuctionService.categoryOfName("SHULKER_BOX"));
        assertEquals("shulker", AuctionService.categoryOfName("WHITE_SHULKER_BOX"));
        assertEquals("spawners", AuctionService.categoryOfName("SPAWNER"));
        assertEquals("spawners", AuctionService.categoryOfName("PIG_SPAWNER"));
        assertEquals("armor", AuctionService.categoryOfName("NETHERITE_HELMET"));
        assertEquals("armor", AuctionService.categoryOfName("ELYTRA"));
        assertEquals("weapons", AuctionService.categoryOfName("NETHERITE_SWORD"));
        assertEquals("weapons", AuctionService.categoryOfName("BOW"));
        assertEquals("weapons", AuctionService.categoryOfName("MACE"));
        assertEquals("tools", AuctionService.categoryOfName("DIAMOND_PICKAXE"));
        assertEquals("tools", AuctionService.categoryOfName("SHEARS"));
        assertEquals("consumables", AuctionService.categoryOfName("SPLASH_POTION"));
        assertEquals("consumables", AuctionService.categoryOfName("POTION"));
        assertNull(AuctionService.categoryOfName("STONE"));
        assertNull(AuctionService.categoryOfName("ENDER_PEARL"));
    }

    @Test
    void timeLeftFormatting() {
        long now = System.currentTimeMillis();
        assertEquals("expired", AuctionService.timeLeft(now - 1000));
        assertTrue(AuctionService.timeLeft(now + 5 * 60_000).endsWith("m"));
        assertTrue(AuctionService.timeLeft(now + 3 * 3_600_000L + 20 * 60_000).contains("h"));
        assertTrue(AuctionService.timeLeft(now + 2 * 86_400_000L + 3 * 3_600_000L).startsWith("2d"));
    }
}
