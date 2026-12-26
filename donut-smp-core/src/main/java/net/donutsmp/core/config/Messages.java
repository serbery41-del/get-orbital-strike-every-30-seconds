package net.donutsmp.core.config;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;

/** MiniMessage helpers, the house colour palette, and exact money parsing/formatting (cents everywhere, never floating point for balances). */
public final class Messages {
    private Messages() {}

    public static final String PINK = "#FF6B9D";
    public static final String GREEN = "#2ECC71";
    public static final String CYAN = "#00E5FF";
    public static final String PURPLE = "#9B59B6";
    public static final String GRAY = "#BDC3C7";
    public static final String RED = "#E74C3C";

    private static final NumberFormat INT = NumberFormat.getIntegerInstance(Locale.US);
    private static final NumberFormat TWO_DP = NumberFormat.getNumberInstance(Locale.US);

    static {
        TWO_DP.setMinimumFractionDigits(2);
        TWO_DP.setMaximumFractionDigits(2);
    }

    public static Component mm(String s) {
        return net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(s);
    }

    public static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    public static void send(Player p, String mini) {
        if (p != null) p.sendMessage(mm(mini));
    }

    public static void actionBar(Player p, String mini) {
        if (p != null) p.sendActionBar(mm(mini));
    }

    public static TextColor color(String hex) {
        return TextColor.fromHexString(hex);
    }

    public static final NamedTextColor RED_TEXT = NamedTextColor.RED;
    public static final NamedTextColor GREEN_TEXT = NamedTextColor.GREEN;

    /** Exact money: $1,234.56 */
    public static String money(long cents) {
        long dollars = cents / 100;
        long rem = Math.abs(cents % 100);
        String sign = cents < 0 ? "-" : "";
        return sign + "$" + INT.format(Math.abs(dollars)) + "." + (rem < 10 ? "0" : "") + rem;
    }

    /** Compact money for lists/scoreboards: $4.5M, $1.2K ... Falls back to exact under $1K. */
    public static String moneyCompact(long cents) {
        double dollars = cents / 100.0;
        double abs = Math.abs(dollars);
        if (abs >= 1_000_000_000_000.0) return "$" + oneDp(dollars / 1_000_000_000_000.0) + "T";
        if (abs >= 1_000_000_000.0) return "$" + oneDp(dollars / 1_000_000_000.0) + "B";
        if (abs >= 1_000_000.0) return "$" + oneDp(dollars / 1_000_000.0) + "M";
        if (abs >= 1_000.0) return "$" + oneDp(dollars / 1_000.0) + "K";
        return money(cents);
    }

    private static String oneDp(double v) {
        String compact = BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        return compact;
    }

    public static String shards(long amount) {
        return INT.format(amount);
    }

    /** Parses "$1,250.50", "1250", "1.5k", "2M" into cents. Throws IllegalArgumentException on garbage. */
    public static long parseMoney(String raw) {
        if (raw == null) throw new IllegalArgumentException("empty amount");
        String s = raw.trim().replace("$", "").replace(",", "").replace(" ", "");
        if (s.isEmpty()) throw new IllegalArgumentException("empty amount");
        long mult = 1;
        char last = Character.toLowerCase(s.charAt(s.length() - 1));
        if (last == 'k') { mult = 1_000L; s = s.substring(0, s.length() - 1); }
        else if (last == 'm') { mult = 1_000_000L; s = s.substring(0, s.length() - 1); }
        else if (last == 'b') { mult = 1_000_000_000L; s = s.substring(0, s.length() - 1); }
        else if (last == 't') { mult = 1_000_000_000_000L; s = s.substring(0, s.length() - 1); }
        try {
            BigDecimal dollars = new BigDecimal(s).multiply(BigDecimal.valueOf(mult));
            return dollars.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw new IllegalArgumentException("not a valid amount: " + raw);
        }
    }

    /** Parses a whole-number amount ("1,000" ok). Throws IllegalArgumentException on garbage. */
    public static long parseWhole(String raw) {
        if (raw == null) throw new IllegalArgumentException("empty amount");
        String s = raw.trim().replace(",", "").replace(" ", "");
        if (s.isEmpty()) throw new IllegalArgumentException("empty amount");
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a whole number: " + raw);
        }
    }

    /** Dollars (double from YAML) to exact cents. */
    public static long dollarsToCents(double dollars) {
        return BigDecimal.valueOf(dollars).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }
}
