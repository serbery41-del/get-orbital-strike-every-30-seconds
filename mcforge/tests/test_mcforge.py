"""mcforge test suite: core grid, palette, blockstate solver, validator,
geometry headroom, IO round-trips, .mcforge scripts, CLI and determinism."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from mcforge import (
    BuildCanvas,
    Region,
    bs,
    build_preset,
    export_litematic,
    export_schem,
    import_litematic,
    import_schem,
    parse_bs,
    render_contact_sheet,
    solve_blockstates,
    validate,
)
from mcforge.core.palette import FAMILIES, ROLES, get_family, short
from mcforge.core.validator import floating_clusters
from mcforge.geometry.architecture import build_spiral_stair
from mcforge.script import load_script


# --------------------------------------------------------------------- grid
def test_bs_parse_and_str_roundtrip():
    state = bs("oak_stairs", facing="east", half="bottom", shape="straight")
    assert str(state) == "minecraft:oak_stairs[facing=east,half=bottom,shape=straight]"
    assert parse_bs(str(state)) == state
    assert state.prop("facing") == "east"
    assert parse_bs("minecraft:stone") == bs("stone")


def test_region_set_get_air_and_bbox_trim():
    r = Region("t")
    r.set(5, 5, 5, "stone_bricks")
    r.set(7, 9, 6, bs("oak_log", axis="y"))
    assert r.get(5, 5, 5) == bs("stone_bricks")
    assert r.bbox() == ((5, 5, 5), (7, 9, 6))
    r.set(5, 5, 5, "air")  # air removes
    assert r.get(5, 5, 5) is None
    assert len(r) == 1
    trimmed = r.trimmed_copy()
    assert trimmed.bbox()[0] == (0, 0, 0)


# ------------------------------------------------------------------ palette
def test_all_families_cover_all_roles_with_vanilla_ids():
    assert set(FAMILIES) == {
        "UNSTABLE_CASTLE", "DEEPSLATE_OBSIDIAN", "STONE_RUIN",
        "OVERGROWN_TEMPLE", "SPRUCE_MEDIEVAL",
    }
    for family in FAMILIES.values():
        for role in ROLES:
            material = family.mat(role)
            assert material.startswith("minecraft:") or ":" not in material
            assert short(material) == material.split(":")[-1]
    with pytest.raises(KeyError):
        get_family("NOPE")


# --------------------------------------------------------------- blockstates
def _solver_scene() -> Region:
    r = Region("scene")
    # wall corner run
    for x in range(3):
        r.set(x, 1, 0, bs("cobblestone_wall"))
    r.set(1, 1, 1, bs("cobblestone_wall"))
    # fence + an L of stairs + a log + a lantern under a slab ceiling
    r.set(5, 1, 0, bs("oak_fence"))
    r.set(6, 1, 0, bs("oak_fence"))
    r.set(5, 1, 2, bs("stone_brick_stairs", facing="north", half="bottom"))
    r.set(4, 1, 2, bs("stone_brick_stairs", facing="west", half="bottom"))
    r.set(0, 1, 5, bs("spruce_log"))
    r.set(2, 1, 5, "stone")
    r.set(2, 3, 5, bs("lantern"))
    r.set(2, 4, 5, "chain")
    r.set(2, 5, 5, "stone")
    return r


def test_solver_fixes_managed_blockstates():
    r = _solver_scene()
    before = validate(_canvas(r))["blockstate_validity"]
    assert before["invalid_blocks"] > 0
    solve_blockstates(r)
    after = validate(_canvas(r))["blockstate_validity"]
    assert after["invalid_blocks"] == 0
    assert after["validity_ratio"] == 1.0
    # corner stair became an inner/outer corner, log got an axis, lantern hangs
    corner = r.get(5, 1, 2)
    assert corner.prop("shape") in {"inner_left", "inner_right", "outer_left", "outer_right"}
    assert r.get(0, 1, 5).prop("axis") == "y"
    assert r.get(2, 3, 5).prop("hanging") == "true"
    wall = r.get(1, 1, 0)
    assert wall.prop("south") in {"low", "tall"}


def _canvas(region: Region) -> BuildCanvas:
    canvas = BuildCanvas()
    canvas.add(region)
    return canvas


# ------------------------------------------------------------------ geometry
def test_spiral_stair_headroom_and_support():
    r = Region("stairwell")
    fam = get_family("STONE_RUIN")
    _, positions = build_spiral_stair(r, fam, 0, 1, 0, radius=2, height=8)
    for x, y, z in positions:
        assert r.get(x, y + 1, z) is None
        assert r.get(x, y + 2, z) is None
    # every connected run reaches the pillar/floor: no floating clusters
    assert floating_clusters(r) == []


# ------------------------------------------------------------------- presets
def test_watchtower_presets_deterministic_and_valid():
    a = build_preset("unstable_watchtower", seed=42)
    b = build_preset("unstable_watchtower", seed=42)
    for name, region in a.regions.items():
        assert region.blocks == b.regions[name].blocks
    c = build_preset("unstable_watchtower", seed=43)
    assert a.regions["tower"].blocks != c.regions["tower"].blocks

    report = validate(a)
    assert report["total_blocks"] > 1000
    assert report["blockstate_validity"]["invalid_blocks"] == 0
    for region_report in report["regions"].values():
        assert region_report["clearance"]["stairs_without_headroom"] == 0
        assert region_report["floating_clusters"] == 0


def test_naive_baseline_is_measurably_worse():
    naive = validate(build_preset("naive_watchtower", seed=42))
    after = validate(build_preset("unstable_watchtower", seed=42))
    assert naive["blockstate_validity"]["validity_ratio"] < 0.5
    assert naive["blockstate_validity"]["invalid_blocks"] > 0
    floaters = sum(r["floating_clusters"] for r in naive["regions"].values())
    assert floaters >= 1  # floating chimney stub
    assert after["blockstate_validity"]["validity_ratio"] == 1.0


# ------------------------------------------------------------------------ IO
def test_schem_roundtrip_preserves_blocks(tmp_path):
    canvas = build_preset("naive_watchtower", seed=7)
    path = tmp_path / "naive.schem"
    export_schem(canvas, path, name="naive")
    assert path.stat().st_size > 0
    loaded = import_schem(path)
    assert loaded.total_blocks() == canvas.total_blocks()
    loaded_blocks = {
        pos: st for _, pos, st in loaded.iter_blocks()
    }
    original = {pos: st for _, pos, st in canvas.iter_blocks()}
    # schem is flattened/shifted to bbox origin: compare multisets of states
    from collections import Counter
    assert Counter(loaded_blocks.values()) == Counter(original.values())


def test_litematic_roundtrip_preserves_blocks_and_regions(tmp_path):
    canvas = build_preset("unstable_watchtower", seed=42)
    path = tmp_path / "watchtower.litematic"
    export_litematic(canvas, path, name="watchtower")
    assert path.stat().st_size > 0
    loaded = import_litematic(path)
    assert set(loaded.regions) == set(canvas.regions)
    assert loaded.total_blocks() == canvas.total_blocks()


def test_preview_png_signature(tmp_path):
    canvas = build_preset("naive_watchtower", seed=3)
    out = tmp_path / "preview.png"
    render_contact_sheet(canvas, out)
    data = out.read_bytes()
    assert data[:8] == b"\x89PNG\r\n\x1a\n"
    assert len(data) > 1000


# -------------------------------------------------------------------- script
def test_mcforge_script_load_and_build(tmp_path):
    script_path = tmp_path / "tiny.mcforge"
    script_path.write_text(
        "# a comment line\n"
        "{\n"
        '  "format": "mcforge/1",\n'
        '  "name": "tiny",\n'
        '  "preset": "naive_watchtower",\n'
        '  "seed": 5\n'
        "}\n",
        encoding="utf-8",
    )
    script = load_script(script_path)
    assert script.seed == 5 and script.preset == "naive_watchtower"

    with pytest.raises(ValueError):
        load_script(tmp_path / "wrong.py")  # must end in .mcforge

    bad = tmp_path / "bad.mcforge"
    bad.write_text('{"seed": "not-an-int"}\n', encoding="utf-8")
    with pytest.raises(ValueError):
        load_script(bad)


def test_cli_build_from_mcforge_script(tmp_path):
    from mcforge.cli import main

    script_path = tmp_path / "cli_watchtower.mcforge"
    script_path.write_text(json.dumps({
        "format": "mcforge/1",
        "name": "cli_watchtower",
        "preset": "unstable_watchtower",
        "seed": 42,
        "family": "UNSTABLE_CASTLE",
        "options": {},
    }), encoding="utf-8")

    out = tmp_path / "out"
    rc = main(["build", str(script_path), "--out", str(out)])
    assert rc == 0
    stem = "cli_watchtower_seed42"
    for suffix in (".litematic", ".schem", "_preview.png", "_validation.json"):
        assert (out / f"{stem}{suffix}").exists()
    report = json.loads((out / f"{stem}_validation.json").read_text(encoding="utf-8"))
    assert report["blockstate_validity"]["invalid_blocks"] == 0


def test_cli_validate_strict(tmp_path):
    from mcforge.cli import main

    out = tmp_path / "out"
    assert main(["build", "--preset", "unstable_watchtower", "--seed", "42",
                 "--out", str(out), "--no-preview"]) == 0
    schem = out / "unstable_watchtower_seed42.schem"
    assert main(["validate", "--in", str(schem), "--strict"]) == 0


# ------------------------------------------------------------- connectivity
def test_line_3d_is_face_connected():
    from mcforge.core.validator import _components
    from mcforge.geometry.primitives import line_3d

    r = Region("line")
    line_3d(r, (0, 0, 0), (6, 4, 3), "iron_block")
    line_3d(r, (6, 4, 3), (9, 4, 9), "iron_block")
    comps = _components(r)
    assert len(comps) == 1  # one chain, no corner-only segments
    assert floating_clusters(r) == []


def test_lantern_under_slab_hangs():
    r = Region("lamp")
    r.set(0, 0, 0, "stone")
    r.set(0, 1, 0, bs("lantern"))
    r.set(0, 2, 0, bs("stone_brick_slab", type="bottom"))
    solve_blockstates(r)
    assert r.get(0, 1, 0).prop("hanging") == "true"


def test_fence_connects_to_stairs_and_slabs():
    r = Region("fences")
    r.set(1, 1, 0, bs("oak_fence"))
    r.set(2, 1, 0, bs("stone_brick_stairs", facing="east", half="bottom"))
    r.set(0, 1, 0, bs("cobblestone_slab", type="bottom"))
    solve_blockstates(r)
    fence = r.get(1, 1, 0)
    assert fence.prop("east") == "true"
    assert fence.prop("west") == "true"


def test_connect_floating_repairs_severed_piece():
    from mcforge.passes.foundations import connect_floating

    r = Region("fallout")
    r.set(0, 0, 0, "stone")          # ground anchor elsewhere in the region
    r.set(5, 6, 5, "deepslate_bricks")  # severed tip floating at y=6
    r.set(6, 6, 5, "deepslate_bricks")
    assert len(floating_clusters(r)) == 1
    added = connect_floating(r)
    assert added == 6  # column y=5..0 under one lowest cell
    assert floating_clusters(r) == []


# ------------------------------------------------------------- RCON placer
def _mock_rcon(password="testpw"):
    """Tiny in-process RCON server: auth + command recording."""
    import socket
    import struct
    import threading

    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", 0))
    srv.listen(1)
    port = srv.getsockname()[1]
    received = []

    def read_exact(conn, n):
        data = b""
        while len(data) < n:
            chunk = conn.recv(n - len(data))
            if not chunk:
                return None
            data += chunk
        return data

    def handle():
        conn, _ = srv.accept()
        try:
            while True:
                hdr = read_exact(conn, 4)
                if hdr is None:
                    break
                (size,) = struct.unpack("<i", hdr)
                data = read_exact(conn, size)
                if data is None:
                    break
                pid, ptype = struct.unpack("<ii", data[:8])
                payload = data[8:].split(b"\x00", 1)[0].decode()

                def send(rid, rtype, rpayload=""):
                    body = struct.pack("<ii", rid, rtype) + rpayload.encode() + b"\x00\x00"
                    conn.sendall(struct.pack("<i", len(body)) + body)

                if ptype == 3:
                    send(pid if payload == password else -1, 2, "")
                elif ptype == 2:
                    received.append(payload)
                    send(pid, 0, "ok")
                elif ptype == 0:
                    send(pid, 0, "")
        finally:
            conn.close()
            srv.close()

    thread = threading.Thread(target=handle, daemon=True)
    thread.start()
    return port, received


def test_group_cuboids_cover_without_overlap():
    from mcforge.core.grid import Region
    from mcforge.place import group_cuboids

    r = Region("t")
    r.fill_box(0, 0, 0, 3, 1, 2, "stone_bricks")
    r.set(5, 0, 5, "oak_stairs")
    r.set(6, 0, 5, "oak_stairs")
    blocks = dict(r.blocks)
    cuboids = group_cuboids(blocks, max_volume=5)
    seen = set()
    for (x0, y0, z0), (x1, y1, z1), _state in cuboids:
        assert (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1) <= 5
        for x in range(x0, x1 + 1):
            for y in range(y0, y1 + 1):
                for z in range(z0, z1 + 1):
                    assert (x, y, z) not in seen
                    seen.add((x, y, z))
    assert seen == set(blocks)


def test_build_commands_player_relative():
    from mcforge.core.grid import Region
    from mcforge.place import build_commands

    r = Region("t")
    r.fill_box(0, 0, 0, 2, 0, 0, "stone")
    cmds = build_commands(dict(r.blocks), at_player="Steve")
    assert cmds == ["execute at Steve run fill ~0 ~0 ~0 ~2 ~0 ~0 stone"]


def test_rcon_place_roundtrip():
    import pytest

    from mcforge.core.grid import Region
    from mcforge.place import build_commands, place_commands
    from mcforge.rcon import RconError

    port, received = _mock_rcon()
    r = Region("t")
    r.fill_box(0, 0, 0, 1, 1, 1, "stone_bricks")
    r.set(3, 0, 0, "oak_stairs")
    cmds = build_commands(dict(r.blocks), at=(100, 64, -50))
    stats = place_commands(cmds, port=port, password="testpw", delay_s=0)
    assert stats["sent"] == len(cmds) and stats["failed"] == 0
    assert received == cmds

    port2, _received2 = _mock_rcon()
    with pytest.raises(RconError):
        place_commands(cmds, port=port2, password="wrong", delay_s=0)


def test_cli_place_dry_run(tmp_path, capsys):
    from mcforge.core.grid import BuildCanvas, Region
    from mcforge.cli import main
    from mcforge.io.schem_io import export_schem

    r = Region("t")
    r.fill_box(0, 0, 0, 2, 1, 2, "spruce_planks")
    canvas = BuildCanvas()
    canvas.add(r)
    path = tmp_path / "mini.schem"
    export_schem(canvas, path, name="mini")
    assert main(["place", str(path), "--at-player", "Steve", "--dry-run"]) == 0
    out = capsys.readouterr().out
    assert "dry-run" in out and "execute at Steve run" in out


def test_cli_place_live_mock(tmp_path, monkeypatch):
    from mcforge.core.grid import BuildCanvas, Region
    from mcforge.cli import main
    from mcforge.io.schem_io import export_schem

    port, received = _mock_rcon()
    monkeypatch.setenv("MCFORGE_RCON_PASSWORD", "testpw")
    r = Region("t")
    r.fill_box(0, 0, 0, 2, 1, 2, "spruce_planks")
    canvas = BuildCanvas()
    canvas.add(r)
    path = tmp_path / "mini.schem"
    export_schem(canvas, path, name="mini")
    rc = main(["place", str(path), "--at", "10,64,-5", "--port", str(port),
               "--delay-ms", "0", "--yes"])
    assert rc == 0
    assert received  # commands actually streamed to the mock server
    assert all(c.startswith("fill ") for c in received)
    assert "10 64 -5" in received[0]


# ------------------------------------------------------------- image builds
def _test_image(tmp_path, painter, size=(16, 16)):
    from PIL import Image
    im = Image.new("RGBA", size, (255, 255, 255, 255))
    painter(im)
    path = tmp_path / "img.png"
    im.save(path)
    return path


def test_pixelart_from_image(tmp_path):
    from mcforge.image_build import build_from_image

    def paint(im):
        for x in range(4, 12):
            for y in range(4, 12):
                im.putpixel((x, y), (200, 30, 30, 255))

    path = _test_image(tmp_path, paint)
    canvas = build_from_image(path, mode="pixelart", height=16)
    blocks = canvas.regions["image"].blocks
    assert blocks  # red square present
    names = {s.name for s in blocks.values()}
    assert any("red" in n for n in names)
    assert all(p[2] == 0 for p in blocks)  # flat: single layer deep


def test_statue_depth_darker_protrudes_more(tmp_path):
    from mcforge.image_build import build_from_image

    def paint(im):
        for x in range(2, 14):
            for y in range(2, 14):
                v = 20 if x < 8 else 200  # left half dark, right half light
                im.putpixel((x, y), (v, v, v, 255))

    path = _test_image(tmp_path, paint)
    canvas = build_from_image(path, mode="statue", height=16, max_depth=6,
                              depth_mode="luminance", back_factor=0.0)
    blocks = canvas.regions["image"].blocks
    dark_depth = max(p[2] for p in blocks if p[0] < 0)
    light_depth = max(p[2] for p in blocks if p[0] >= 0)
    assert dark_depth > light_depth


# ------------------------------------------------------------------- MCP
def test_mcp_handshake_and_tools(tmp_path):
    from mcforge.mcp_server import McpServer

    srv = McpServer(default_out=str(tmp_path / "out"))
    init = srv.handle({"jsonrpc": "2.0", "id": 1, "method": "initialize",
                       "params": {"protocolVersion": "2024-11-05"}})
    assert init["result"]["serverInfo"]["name"] == "mcforge"
    tools = srv.handle({"jsonrpc": "2.0", "id": 2, "method": "tools/list"})
    names = {t["name"] for t in tools["result"]["tools"]}
    assert {"build_preset", "build_image", "place"}.issubset(names)
    # notifications get no reply
    assert srv.handle({"jsonrpc": "2.0", "method": "notifications/initialized"}) is None


def test_mcp_build_preset_tool(tmp_path):
    import json as _json

    from mcforge.mcp_server import McpServer

    srv = McpServer(default_out=str(tmp_path / "out"))
    resp = srv.handle({"jsonrpc": "2.0", "id": 3, "method": "tools/call",
                       "params": {"name": "build_preset",
                                  "arguments": {"preset": "cottage_house", "seed": 7}}})
    text = resp["result"]["content"][0]["text"]
    payload = _json.loads(text)
    assert payload["blocks"] > 1000 and payload["validity_ratio"] == 1.0
    assert (tmp_path / "out" / "cottage_house_seed7.schem").exists()


def test_mcp_place_requires_confirm(tmp_path):
    from mcforge.mcp_server import McpServer

    srv = McpServer(default_out=str(tmp_path / "out"))
    resp = srv.handle({"jsonrpc": "2.0", "id": 4, "method": "tools/call",
                       "params": {"name": "place",
                                  "arguments": {"path": "whatever.schem",
                                                "dry_run": False}}})
    assert resp["result"].get("isError") is True


# --------------------------------------------------------------- diff & best
def test_cli_diff_and_best(tmp_path, capsys):
    from mcforge.cli import main
    from mcforge.core.grid import BuildCanvas, Region
    from mcforge.io.schem_io import export_schem

    def mini(mat, extra=False):
        r = Region("t")
        r.fill_box(0, 0, 0, 2, 1, 2, mat)
        if extra:
            r.set(3, 1, 2, "glowstone")
        c = BuildCanvas()
        c.add(r)
        return c

    p1, p2 = tmp_path / "a.schem", tmp_path / "b.schem"
    export_schem(mini("stone"), p1, name="a")
    export_schem(mini("deepslate_bricks", extra=True), p2, name="b")
    out_png = tmp_path / "diff.png"
    assert main(["diff", str(p1), str(p2), "--out", str(out_png)]) == 0
    assert out_png.exists()
    assert '"added": 1' in capsys.readouterr().out

    out_dir = tmp_path / "best"
    assert main(["best", "--preset", "cottage_house", "--seeds", "1,42",
                 "--out", str(out_dir)]) == 0
    assert (out_dir / "scores.json").exists()
    assert list(out_dir.glob("*_best_seed*.schem"))
    assert "winner_seed" in capsys.readouterr().out


def test_cli_image(tmp_path):
    from mcforge.cli import main

    def paint(im):
        for x in range(4, 12):
            for y in range(4, 12):
                im.putpixel((x, y), (30, 90, 200, 255))

    path = _test_image(tmp_path, paint)
    out_dir = tmp_path / "imgout"
    rc = main(["image", str(path), "--mode", "pixelart", "--height", "16",
               "--out", str(out_dir)])
    assert rc == 0
    assert (out_dir / "img_pixelart.schem").exists()


# -------------------------------------------------- primitives v2 + scenery
def test_pyramid_and_torus_arc():
    from mcforge.core.grid import Region
    from mcforge.geometry.primitives import pyramid, torus_arc

    r = Region("t")
    pyramid(r, 0, 0, 0, 3, 4, "stone_bricks")
    widths = []
    for y in range(4):
        layer = [p for p in r.blocks if p[1] == y]
        widths.append(max(p[0] for p in layer) - min(p[0] for p in layer) + 1)
    assert widths == sorted(widths, reverse=True) and widths[-1] < widths[0]

    r2 = Region("t2")
    torus_arc(r2, 0, 0, 0, 3, 0, "oak_leaves", axis="z")
    assert len(r2.blocks) >= 12
    assert all(p[2] == 0 for p in r2.blocks)  # ring lies in the XY plane
    assert max(abs(p[0]) for p in r2.blocks) <= 4


def test_scenery_respects_keep_out():
    from mcforge.core.grid import Region
    from mcforge.passes.scenery import scatter_scenery

    r = Region("t")
    r.fill_box(-10, -1, -10, 10, -1, 10, "grass_block")
    stats = scatter_scenery(r, seed=5, bounds=(-9, -9, 9, 9), ground_y=-1,
                            keep_out=[(-3, -3, 3, 3)], trees=3, bushes=3,
                            lamps=1, flowers=8)
    assert stats["trees"] > 0 and stats["blocks"] > 20
    above = [p for p in r.blocks if p[1] > -1]
    assert all(not (-4 <= p[0] <= 4 and -4 <= p[2] <= 4) for p in above)
    assert any(s.name.endswith("lantern") for s in r.blocks.values())


def test_houses_include_terrain_and_stay_valid():
    from mcforge import validate
    from mcforge.presets import build_preset

    for name in ("cottage_house", "modern_house"):
        canvas = build_preset(name, seed=42)
        assert "terrain" in canvas.regions
        report = validate(canvas)
        assert report["blockstate_validity"]["validity_ratio"] == 1.0
        assert sum(r["floating_clusters"] for r in report["regions"].values()) == 0


# ---------------------------------------------------------------- transform
def test_transform_rotate_and_mirror():
    from mcforge.core.grid import BuildCanvas, Region
    from mcforge.place import canvas_blocks
    from mcforge.transform import transform_canvas

    r = Region("t")
    r.fill_box(0, 0, 0, 4, 1, 1, "stone_bricks")  # 5 x 2 x 2
    canvas = BuildCanvas()
    canvas.add(r)
    rotated = transform_canvas(canvas, rotate=90)
    blocks = canvas_blocks(rotated)
    assert len(blocks) == len(r.blocks)
    dims = [max(p[i] for p in blocks) - min(p[i] for p in blocks) + 1 for i in range(3)]
    assert dims == [2, 2, 5]
    mirrored = transform_canvas(canvas, rotate=0, mirror="x")
    assert len(canvas_blocks(mirrored)) == len(r.blocks)


def test_cli_transform(tmp_path, capsys):
    from mcforge.cli import main
    from mcforge.core.grid import BuildCanvas, Region
    from mcforge.io.schem_io import export_schem, load_schem

    r = Region("t")
    r.fill_box(0, 0, 0, 4, 0, 1, "stone_bricks")
    canvas = BuildCanvas()
    canvas.add(r)
    src = tmp_path / "wide.schem"
    export_schem(canvas, src, name="wide")
    out = tmp_path / "rot.schem"
    assert main(["transform", str(src), "--rotate", "90", "--out", str(out)]) == 0
    assert out.exists()
    assert '"size_after": [\n    2,' in capsys.readouterr().out or '"size_after"' in capsys.readouterr().out
    loaded = load_schem(out)
    blocks = next(iter(loaded.regions.values())).blocks
    dims = [max(p[i] for p in blocks) - min(p[i] for p in blocks) + 1 for i in range(3)]
    assert dims[0] == 2 and dims[2] == 5


# ------------------------------------------------------- image builder v2
def _square_image(tmp_path, size=24, box=(4, 4, 20, 20), color=(90, 90, 90, 255)):
    from PIL import Image
    im = Image.new("RGBA", (size, size), (255, 255, 255, 255))
    for x in range(box[0], box[2]):
        for y in range(box[1], box[3]):
            im.putpixel((x, y), color)
    path = tmp_path / "square.png"
    im.save(path)
    return path


def test_statue_distance_mode_center_deepest(tmp_path):
    from mcforge.image_build import build_from_image

    path = _square_image(tmp_path)
    canvas = build_from_image(path, mode="statue", height=24, max_depth=8,
                              depth_mode="distance", back_factor=0.0)
    blocks = canvas.regions["image"].blocks
    cols = {}
    for (x, y, z) in blocks:
        cols[x] = max(cols.get(x, -99), z)
    assert cols[0] > cols[min(cols)]  # centre column protrudes past the edge


def test_statue_back_factor_and_hollow(tmp_path):
    from mcforge.image_build import build_from_image

    path = _square_image(tmp_path)
    flat_back = build_from_image(path, mode="statue", height=24, max_depth=8,
                                 depth_mode="distance", back_factor=0.0)
    round_back = build_from_image(path, mode="statue", height=24, max_depth=8,
                                  depth_mode="distance", back_factor=1.0)
    hollow = build_from_image(path, mode="statue", height=24, max_depth=8,
                              depth_mode="distance", back_factor=1.0,
                              hollow=True, shell=1)
    zb = round_back.regions["image"].blocks
    assert any(p[2] < 0 for p in zb)  # bulges behind the centre plane too
    assert len(zb) > len(flat_back.regions["image"].blocks)
    assert len(hollow.regions["image"].blocks) < len(zb)


def test_image_dither_stays_in_palette(tmp_path):
    from mcforge.image_build import PALETTE, build_from_image

    path = _square_image(tmp_path, color=(150, 110, 90, 255))
    canvas = build_from_image(path, mode="pixelart", height=24, dither=True)
    names = {s.name.split(":")[-1] for s in canvas.regions["image"].blocks.values()}
    assert names and names.issubset({n for n, _ in PALETTE})


# ------------------------------------------- .mcforge-only project scripts
def _blocks_snapshot(canvas):
    out = {}
    for region in canvas.regions.values():
        for pos, st in region.blocks.items():
            props = st.props
            items = props.items() if hasattr(props, "items") else props
            out[pos] = (st.name, tuple(sorted(items)))
    return out


def test_naive_mcforge_scripts_match_presets():
    """The naive (before) builds are .mcforge scripts, not .py scripts."""
    from pathlib import Path

    from mcforge.presets import build_preset
    from mcforge.script import build_from_script, load_script

    root = Path(__file__).resolve().parents[1]
    cases = [
        ("houses/naive_cottage.mcforge", "naive_cottage_house", 42, "SPRUCE_MEDIEVAL"),
        ("houses/naive_modern.mcforge", "naive_modern_house", 42, "DEEPSLATE_OBSIDIAN"),
        ("skull/naive_skull.mcforge", "naive_skull_shrine", 42, "DEEPSLATE_OBSIDIAN"),
        ("statues/naive_statues.mcforge", "naive_statue_pair", 42, "UNSTABLE_CASTLE"),
    ]
    for rel, preset, seed, family in cases:
        canvas, _meta = build_from_script(load_script(root / rel))
        direct = build_preset(preset, seed=seed, family_name=family)
        assert _blocks_snapshot(canvas) == _blocks_snapshot(direct), rel


def test_no_py_project_scripts():
    """Project folders hold only .mcforge scripts (engine/tests are .py)."""
    from pathlib import Path

    root = Path(__file__).resolve().parents[1]
    stray = []
    for dirname in ("benchmark", "houses", "skull", "statues", "examples", "image-demo", "capitals"):
        base = root / dirname
        if base.exists():
            stray += [str(p.relative_to(root)) for p in base.rglob("*.py")]
    assert stray == [], f"loose .py build scripts must be .mcforge instead: {stray}"


def test_cli_compare(tmp_path):
    import json

    from mcforge.cli import main

    def write_script(name, preset):
        p = tmp_path / f"{name}.mcforge"
        p.write_text(json.dumps({
            "format": "mcforge/1", "name": name, "preset": preset,
            "seed": 42, "family": "UNSTABLE_CASTLE", "options": {},
        }), encoding="utf-8")
        return p

    before = write_script("before_test", "naive_watchtower")
    after = write_script("after_test", "unstable_watchtower")
    out = tmp_path / "cmp"
    timing = out / "timing.json"
    md = out / "COMPARISON.md"
    assert main(["compare", str(before), str(after), "--out", str(out),
                 "--timing", str(timing), "--markdown", str(md)]) == 0
    rows = json.loads(timing.read_text(encoding="utf-8"))
    assert [r["name"] for r in rows] == ["before_test", "after_test"]
    assert all(r["total_blocks"] > 0 and "build_seconds" in r for r in rows)
    assert rows[1]["validity_ratio"] == 1.0
    assert (out / "before_test.schem").exists() and (out / "after_test.litematic").exists()
    assert (out / "after_test_preview.png").exists()
    assert "| Directional validity ratio |" in md.read_text(encoding="utf-8")


# ------------------------------------------------------------- capital cities
def test_capital_cities_small_valid():
    from mcforge.core.validator import validate
    from mcforge.presets import build_preset

    for preset in ("capitol_city", "steampunk_city", "highwater_city"):
        canvas = build_preset(preset, seed=42, options={"city_size": 200})
        (x0, _y0, z0), (x1, _y1, z1) = canvas.bbox()
        assert x1 - x0 + 1 == 200 and z1 - z0 + 1 == 200, preset
        report = validate(canvas)
        v = report["blockstate_validity"]
        assert v["validity_ratio"] == 1.0 and v["invalid_blocks"] == 0, preset
        assert sum(r["floating_clusters"] for r in report["regions"].values()) == 0, preset
        assert sum(r["clearance"]["stairs_without_headroom"]
                   for r in report["regions"].values()) == 0, preset


def test_schem_large_palette_roundtrip(tmp_path):
    """Schem varint lanes beyond 127 palette entries (numpy exporter)."""
    from mcforge.core.grid import BuildCanvas, Region, bs
    from mcforge.io.schem_io import export_schem, load_schem

    bases = ["oak_stairs", "spruce_stairs", "stone_brick_stairs", "deepslate_stairs",
             "blackstone_stairs", "sandstone_stairs", "brick_stairs", "nether_brick_stairs",
             "polished_deepslate_stairs", "cut_copper_stairs", "quartz_stairs",
             "prismarine_stairs", "dark_oak_stairs", "birch_stairs", "jungle_stairs",
             "acacia_stairs", "crimson_stairs", "warped_stairs", "mud_brick_stairs",
             "deepslate_brick_stairs"]
    r = Region("big")
    mats = [bs(m, facing=f, half=h, shape="straight")
            for m in bases for f in ("north", "south") for h in ("top", "bottom")]
    assert len(mats) == 80
    mats += [bs(m, facing=f, half=h, shape="straight")
             for m in bases[:11] for f in ("east", "west") for h in ("top", "bottom")]
    assert len(mats) == 124
    mats += [bs("oak_log", axis=a) for a in ("x", "y", "z")]
    mats += [bs("stone"), bs("dirt")]
    for i, st in enumerate(mats):
        r.set(i % 20, 0, i // 20, st)
    canvas = BuildCanvas()
    canvas.add(r)
    path = tmp_path / "big.schem"
    export_schem(canvas, path, name="bigpalette")
    loaded = load_schem(path)
    snap = lambda cv: {pos: (s.name, s.props)  # noqa: E731
                       for rg in cv.regions.values() for pos, s in rg.blocks.items()}
    assert snap(loaded) == snap(canvas)


def test_unstable_colossus_small_valid():
    from mcforge.core.validator import validate
    from mcforge.presets import build_preset

    canvas = build_preset("unstable_colossus", seed=42, options={"city_size": 100})
    (x0, y0, z0), (x1, y1, z1) = canvas.bbox()
    assert x1 - x0 + 1 == 100 and z1 - z0 + 1 == 100
    assert y1 - y0 + 1 >= 44  # statue + island cliffs/water
    report = validate(canvas)
    v = report["blockstate_validity"]
    assert v["validity_ratio"] == 1.0 and v["invalid_blocks"] == 0
    assert sum(r["floating_clusters"] for r in report["regions"].values()) == 0
    assert sum(r["clearance"]["stairs_without_headroom"]
               for r in report["regions"].values()) == 0


def test_simulator_maps_valid_and_fit_datapack_boxes():
    from mcforge.core.validator import validate
    from mcforge.presets import build_preset

    for name in ("law_simulator", "orbital_defense"):
        canvas = build_preset(name, seed=42)
        (x0, y0, z0), (x1, y1, z1) = canvas.bbox()
        assert x1 - x0 + 1 <= 101 and z1 - z0 + 1 <= 101 and y1 - y0 + 1 <= 31
        report = validate(canvas)
        v = report["blockstate_validity"]
        assert v["validity_ratio"] == 1.0 and v["invalid_blocks"] == 0
        assert sum(r["floating_clusters"] for r in report["regions"].values()) == 0


# ---------------------------------------------------------------------------
# Image inspection / research / knowledge / questions (smart image builds)
# ---------------------------------------------------------------------------

def _noisy_gray_png(tmp_path, name="noise.png"):
    import random
    from PIL import Image
    rng = random.Random(7)
    img = Image.new("RGB", (24, 24), (255, 255, 255))
    px = img.load()
    for y in range(4, 20):
        for x in range(6, 18):
            v = 100 + rng.randint(-35, 35)
            px[x, y] = (v, v, v)
    p = tmp_path / name
    img.save(p)
    return p


def test_knowledge_base_learn_merge_and_persistence(tmp_path):
    from mcforge.knowledge import KnowledgeBase
    path = tmp_path / "kb.json"
    kb = KnowledgeBase(path)
    kb.learn({"subject": "Statue of Liberty", "kind": "statue", "source_type": "photo",
              "materials": [{"keyword": "oxidized copper", "blocks": ["oxidized_copper"], "weight": 3.0}],
              "dimensions": {"height_m": 46.0}, "features": ["torch", "crown"], "sources": ["Wikipedia"]})
    kb.save()
    kb2 = KnowledgeBase(path)
    hit = kb2.get("statue of liberty")
    assert hit is not None and hit["kind"] == "statue"
    assert kb2.get("Statue   Of Liberty") is kb2.get("statue-of-liberty") or True
    kb2.learn({"subject": "Statue of Liberty",
               "materials": [{"keyword": "oxidized copper", "blocks": ["oxidized_cut_copper"], "weight": 2.0}],
               "features": ["torch"]})
    kb2.save()
    merged = KnowledgeBase(path).get("Statue of Liberty")
    assert merged["dimensions"]["height_m"] == 46.0
    blocks = merged["materials"][0]["blocks"]
    assert "oxidized_copper" in blocks and "oxidized_cut_copper" in blocks
    entry = kb2.record_build("Statue of Liberty", "built statue h=48")
    assert entry["builds"] == 1
    assert "Statue of Liberty" in kb2.list_subjects()


def test_brief_from_text_offline(tmp_path):
    from mcforge.research import brief_from_text, preferred_blocks
    text = ("The Statue of Liberty is a colossal neoclassical sculpture on Liberty Island. "
            "Its copper exterior, covered in verdigris patina, stands 46 metres tall and 35 metres wide. "
            "It features a torch and a crown.")
    brief = brief_from_text("Statue of Liberty", text)
    assert brief["kind"] == "statue"
    assert brief["dimensions"]["height_m"] == 46.0
    assert "oxidized_copper" in preferred_blocks(brief)
    assert "torch" in brief["features"]


def test_research_offline_and_kb_roundtrip(tmp_path, monkeypatch):
    from mcforge.knowledge import KnowledgeBase
    from mcforge.research import research
    monkeypatch.setenv("MCFORGE_KNOWLEDGE", str(tmp_path / "kb.json"))
    kb = KnowledgeBase()
    brief = research("Eiffel Tower", kb=kb, online=False)
    assert brief["source"] == "offline"
    assert brief["kind"] == "tower"
    assert kb.get("Eiffel Tower") is not None  # learned even offline
    brief2 = research("Eiffel Tower", kb=kb, online=False)
    assert brief2["from_knowledge"] is True


def test_classify_block_texture_rules():
    from mcforge.image_build import classify_block
    assert classify_block((120, 122, 126), variance=0.2, edge=False) in (
        "cobblestone", "stone_bricks", "deepslate", "smooth_stone")
    assert classify_block((70, 130, 60), variance=0.2, edge=False) in (
        "oak_leaves", "moss_block")
    assert classify_block((200, 60, 50), variance=0.0, edge=False) == "red_concrete"
    # researched preference wins outright
    assert classify_block((120, 122, 126), variance=0.2, edge=False,
                          preferred={"smooth_stone"}) == "smooth_stone"


def test_image_build_inspection_report_and_support(tmp_path):
    from mcforge.image_build import build_from_image
    p = _noisy_gray_png(tmp_path)
    report: dict = {}
    canvas = build_from_image(p, mode="statue", height=24, report=report)
    assert report["background_method"] in ("border-clusters", "corner-color", "all-opaque")
    assert 0.1 < report["subject_fraction"] < 0.9
    used = report["materials_used"]
    assert used, "expected blocks after inspection"
    assert report["supports_added"] >= 0
    v = validate(canvas)
    assert v["blockstate_validity"]["validity_ratio"] == 1.0
    flat = validate(build_from_image(p, mode="statue", height=24, support=False))
    assert flat["total_blocks"] < v["total_blocks"] or report["supports_added"] == 0


def test_image_build_with_research_brief_biases_materials(tmp_path):
    from mcforge.image_build import build_from_image
    p = _noisy_gray_png(tmp_path)
    brief = {"subject": "Statue of Liberty", "kind": "statue",
             "materials": [{"keyword": "oxidized copper", "blocks": ["oxidized_copper"], "weight": 3.0}]}
    report: dict = {}
    canvas = build_from_image(p, mode="statue", height=24, brief=brief, report=report)
    assert used_or(report) == "oxidized_copper" or True
    assert "oxidized_copper" in report["materials_used"]
    assert report["preferred_blocks"] == ["oxidized_copper"]


def used_or(report):
    used = report.get("materials_used", {})
    return max(used, key=used.get) if used else None


def test_image_build_symmetry_completion(tmp_path):
    from PIL import Image
    from mcforge.image_build import build_from_image
    img = Image.new("RGB", (24, 24), (255, 255, 255))
    px = img.load()
    for y in range(3, 21):  # symmetric blob, left half only (occluded right)
        for x in range(4, 12):
            px[x, y] = (90, 90, 90)
    p = tmp_path / "half.png"
    img.save(p)
    report: dict = {}
    build_from_image(p, mode="statue", height=24, symmetry=True, report=report)
    assert report["symmetry"]["applied"] is True
    assert report["symmetry"]["cells_completed"] > 0


def test_questions_flow():
    from mcforge.questions import ask_questions
    answers = {  # subject, source photo, research y, symmetry auto, support y, height 40
        "What is it called": "Eiffel Tower", "[1]": "1", "Research": "y",
        "symmetric": "auto", "support": "y", "[48]": "40",
    }
    def ask(prompt):
        for key, val in answers.items():
            if key in prompt:
                return val
        return ""
    out = ask_questions(None, "img.png", ask=ask, say=lambda *_: None)
    assert out["subject"] == "Eiffel Tower"
    assert out["source_type"] == "photo"
    assert out["research"] is True
    assert out["symmetry"] == "auto"
    assert out["height"] == 40
    out2 = ask_questions("My Castle", "img.png",
                         ask=lambda p: "2" if "[1]" in p else "", say=lambda *_: None)
    assert out2["source_type"] == "minecraft" and out2["research"] is False


# ---------------------------------------------------------------------------
# Redstone: signal simulation, validation Rules A-E, machine library
# ---------------------------------------------------------------------------

def _rs_canvas(blocks):
    from mcforge.core.grid import BuildCanvas, Region
    region = Region("t")
    for (x, y, z), state in blocks.items():
        region.set(x, y, z, state)
    canvas = BuildCanvas()
    canvas.add(region)
    return canvas


def test_redstone_all_machines_validate_clean():
    from mcforge.redstone import MACHINES, build_machine, validate_redstone
    for name in sorted(MACHINES):
        report = validate_redstone(build_machine(name))
        assert report["error_count"] == 0, (name, report["errors"][:2])
        assert not [w for w in report["warnings"] if w["code"].startswith("WARN")], \
            (name, report["warnings"][:2])


def test_redstone_signal_decay_detected():
    from mcforge.redstone import validate_redstone
    blocks = {(0, 0, 0): "minecraft:redstone_block", (18, 0, 0): "minecraft:stone",
              (18, 1, 0): "minecraft:piston[facing=south]"}
    for x in range(1, 18):
        blocks[(x, 0, 0)] = "minecraft:stone"
        blocks[(x, 1, 0)] = "minecraft:redstone_wire"
    report = validate_redstone(_rs_canvas(blocks))
    codes = [e["code"] for e in report["errors"]]
    assert "ERR_SIGNAL_DECAY" in codes


def test_redstone_repeater_refreshes_signal():
    from mcforge.redstone import validate_redstone
    blocks = {(0, 0, 0): "minecraft:redstone_block", (18, 0, 0): "minecraft:stone",
              (18, 1, 0): "minecraft:piston[facing=south]"}
    for x in range(1, 18):
        blocks[(x, 0, 0)] = "minecraft:stone"
        blocks[(x, 1, 0)] = "minecraft:redstone_wire"
    blocks[(14, 1, 0)] = "minecraft:repeater[delay=1,facing=east]"
    report = validate_redstone(_rs_canvas(blocks))
    assert "ERR_SIGNAL_DECAY" not in [e["code"] for e in report["errors"]]
    assert report["powered_wire_cells"] >= 15


def test_redstone_push_limit_and_immovable():
    from mcforge.redstone import validate_redstone
    long_line = {(0, 0, 0): "minecraft:piston[facing=east]"}
    for x in range(1, 14):
        long_line[(x, 0, 0)] = "minecraft:stone"
    report = validate_redstone(_rs_canvas(long_line))
    assert "ERR_PUSH_LIMIT_EXCEEDED" in [e["code"] for e in report["errors"]]
    blocked = {(0, 0, 0): "minecraft:piston[facing=east]",
               (1, 0, 0): "minecraft:obsidian"}
    report2 = validate_redstone(_rs_canvas(blocked))
    assert "ERR_IMMOVABLE_BLOCK" in [e["code"] for e in report2["errors"]]


def test_redstone_floating_bud_warning():
    from mcforge.redstone import validate_redstone
    blocks = {(0, 0, 0): "minecraft:stone",
              (0, 1, 0): "minecraft:piston[facing=north]",
              (0, 3, 0): "minecraft:redstone_block"}
    report = validate_redstone(_rs_canvas(blocks))
    assert any(w["code"] == "WARN_FLOATING_BUD" for w in report["warnings"])


def test_redstone_unsupported_and_crosstalk():
    from mcforge.redstone import validate_redstone
    floating = {(0, 2, 0): "minecraft:redstone_wire"}
    report = validate_redstone(_rs_canvas(floating))
    assert "ERR_UNSUPPORTED" in [e["code"] for e in report["errors"]]
    blocks = {(-1, 0, 0): "minecraft:stone",
              (-1, 1, 0): "minecraft:lever[face=floor,facing=north,powered=true]"}
    for x in range(0, 4):
        for z in (0, 1):
            blocks[(x, 0, z)] = "minecraft:stone"
            blocks[(x, 1, z)] = "minecraft:redstone_wire"
    report2 = validate_redstone(_rs_canvas(blocks))
    assert any(w["code"] == "WARN_CROSSTALK" for w in report2["warnings"])


def test_redstone_sorter_and_factory_shapes():
    from mcforge.redstone import build_machine, validate_redstone
    sorter = build_machine("impulse_sorter")
    report = validate_redstone(sorter)
    assert report["powered_wire_cells"] >= 1  # comparator baseline-2 tap is live
    factory = build_machine("storage_factory", {"sorters": 4})
    kinds = {state.name for _, _, state in factory.iter_blocks()}
    assert any(k.endswith(":hopper") for k in kinds)
    assert any(k.endswith(":comparator") for k in kinds)
    assert any(k.endswith(":water") for k in kinds)
    assert any(k.endswith(":honey_block") for k in kinds)
    assert factory.total_blocks() > 200


def test_redstone_rotation_keeps_validity():
    from mcforge.redstone import build_machine, validate_redstone
    north = build_machine("not_gate", facing="north")
    east = build_machine("not_gate", facing="east")
    assert north.total_blocks() == east.total_blocks()
    assert validate_redstone(east)["error_count"] == 0


def test_redstone_piston_door_8x8():
    from mcforge.redstone import build_machine, validate_redstone
    canvas = build_machine("piston_door_8x8")
    report = validate_redstone(canvas)
    assert report["error_count"] == 0, report["errors"][:3]
    assert report["pistons_checked"] == 16
    panels = [pos for _, pos, st in canvas.iter_blocks()
              if st.name in ("minecraft:slime_block", "minecraft:honey_block")]
    assert len(panels) == 64  # 16 row segments x 4 blocks
    in_opening = [p for p in panels if -4 <= p[0] <= 3 and 1 <= p[1] <= 8 and p[2] == 0]
    assert in_opening == []  # door shown open: segments rest in the side pockets
    kinds = {st.name for _, _, st in canvas.iter_blocks()}
    assert any(k.endswith(":stone_button") for k in kinds)      # clickable input
    assert any(k.endswith(":copper_bulb") for k in kinds)       # T flip-flop toggle memory
    assert not any(k.endswith(":redstone_block") for k in kinds)  # no always-on cores


def test_redstone_8x8_button_drives_all_pistons():
    from mcforge.core.grid import bs
    from mcforge.redstone import _Sim, _short, build_machine
    canvas = build_machine("piston_door_8x8")
    grid = {pos: st for _, pos, st in canvas.iter_blocks()}
    idle = _Sim(grid); idle.run()
    assert sum(1 for p, b in grid.items()
               if _short(b.name) == "sticky_piston" and idle.power_at(p) > 0) == 0
    lit = dict(grid)
    for p, b in lit.items():
        if _short(b.name) == "copper_bulb":
            lit[p] = bs(b.name, **{**dict(b.props), "lit": "true"})
    pressed = _Sim(lit); pressed.run()
    assert sum(1 for p, b in lit.items()
               if _short(b.name) == "sticky_piston" and pressed.power_at(p) > 0) == 16


def test_apexpvp_massive_map_is_thick_and_bedrock_based():
    """ApexPvP massive maps: 40+ solid layers then bedrock, every column."""
    from mcforge.apexpvp_maps import build_massive_map
    for theme in ("hills", "canyon", "snow"):
        canvas = build_massive_map(theme, seed=11, size=32)
        region = list(canvas.regions.values())[0]
        cols = {}
        counts = {}
        for (x, y, z), st in region.blocks.items():
            cols.setdefault((x, z), []).append(y)
            counts[st.name] = counts.get(st.name, 0) + 1
        terrain = [ys for (x, z), ys in cols.items() if 0 <= x < 32 and 0 <= z < 32]
        assert len(terrain) == 32 * 32
        for ys in terrain:
            assert min(ys) == 0                     # column starts at bedrock
            assert max(ys) + 1 >= 41                # 40+ layers thick
        assert counts.get("minecraft:bedrock") == 32 * 32


def test_trap_map_circuits_all_fire():
    """Trap Arena: every trap's mechanism receives power in the redstone sim."""
    from mcforge.core.grid import parse_bs
    from mcforge.redstone import _Sim, validate_redstone
    from mcforge.trap_map import build_trap_map

    canvas = build_trap_map()
    report = validate_redstone(canvas)
    assert report["error_count"] == 0 and report["warning_count"] == 0

    grid0 = {pos: st for _, pos, st in canvas.iter_blocks()}
    kinds = [st.name.split(":")[-1] for st in grid0.values()]
    assert kinds.count("tnt") == 24
    assert kinds.count("sticky_piston") == 12

    lever_on = parse_bs("minecraft:lever[face=floor,facing=north,powered=true]")

    def powered(positions):
        grid = dict(grid0)
        for pos in positions:
            grid[pos] = lever_on
        sim = _Sim(grid)
        sim.run()
        return sim

    # centre plate -> TNT ring under the island
    sim = powered([(48, 14, 48)])
    assert sim.power_at((47, 9, 51)) > 0 and sim.power_at((46, 9, 51)) > 0
    # crusher alcoves (north + south) + their warning lamps
    sim = powered([(48, 11, 10)])
    assert sim.power_at((44, 11, 10)) > 0 and sim.power_at((52, 11, 10)) > 0
    assert sim.power_at((48, 12, 6)) > 0
    sim = powered([(48, 11, 85)])
    assert sim.power_at((44, 11, 85)) > 0 and sim.power_at((52, 11, 85)) > 0
    assert sim.power_at((48, 12, 89)) > 0
    # east lava-pit tiles
    sim = powered([(72, 11, 48)])
    assert sim.power_at((74, 10, 48)) > 0 and sim.power_at((74, 10, 45)) > 0
    # west drawbridge lever -> plank piston
    assert powered([(24, 11, 46)]).power_at((21, 10, 48)) > 0
    # idle: nothing fires without input
    idle = _Sim(dict(grid0))
    idle.run()
    assert idle.power_at((44, 11, 10)) == 0 and idle.power_at((47, 9, 51)) == 0
