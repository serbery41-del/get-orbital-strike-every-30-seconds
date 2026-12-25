package net.donutsmp.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.donutsmp.core.ah.AuctionService;
import net.donutsmp.core.orders.OrderService;
import net.donutsmp.core.shop.ShopService;
import org.bukkit.Material;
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
        assertEquals("shulker", AuctionService.categoryOf(Material.SHULKER_BOX));
        assertEquals("spawners", AuctionService.categoryOf(Material.SPAWNER));
        assertEquals("armor", AuctionService.categoryOf(Material.NETHERITE_HELMET));
        assertEquals("armor", AuctionService.categoryOf(Material.ELYTRA));
        assertEquals("weapons", AuctionService.categoryOf(Material.NETHERITE_SWORD));
        assertEquals("weapons", AuctionService.categoryOf(Material.BOW));
        assertEquals("tools", AuctionService.categoryOf(Material.DIAMOND_PICKAXE));
        assertEquals("consumables", AuctionService.categoryOf(Material.COOKED_BEEF));
        assertEquals("consumables", AuctionService.categoryOf(Material.SPLASH_POTION));
        assertEquals("blocks", AuctionService.categoryOf(Material.STONE));
        assertEquals("misc", AuctionService.categoryOf(Material.ENDER_PEARL));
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
