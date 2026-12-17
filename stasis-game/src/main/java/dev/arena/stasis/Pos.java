package dev.arena.stasis;

/** Block position inside the game world. */
public record Pos(int x, int y, int z) {
    public Pos offset(int dx, int dy, int dz) { return new Pos(x + dx, y + dy, z + dz); }

    public String encode() { return x + "," + y + "," + z; }

    public static Pos decode(String text) {
        String[] p = text.split(",");
        if (p.length != 3) throw new IllegalArgumentException("bad position: " + text);
        return new Pos(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()));
    }
}
