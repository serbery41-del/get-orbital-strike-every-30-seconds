"""Built-in Material Families: semantic block roles for 1.21.11 vanilla materials.

Architecture helpers and passes speak in *roles* (base, trim, cracked, ...)
and the family resolves them to concrete block ids, so the same tower plan
can be restyled by swapping one family for another.
"""

from __future__ import annotations

from dataclasses import dataclass

ROLES = (
    "base", "accent", "trim", "cracked", "mossy",
    "stair", "slab", "wall", "pillar", "roof",
    "glass", "light", "rubble",
    "wood", "wood_stair", "wood_slab",
)


@dataclass(frozen=True)
class MaterialFamily:
    name: str
    base: str
    accent: str
    trim: str
    cracked: str
    mossy: str
    stair: str
    slab: str
    wall: str
    pillar: str
    roof: str
    glass: str
    light: str
    rubble: str
    wood: str
    wood_stair: str
    wood_slab: str

    def mat(self, role: str) -> str:
        """Resolve a role name ('base', 'trim', ...) to a block id. Raises KeyError for unknown roles."""
        try:
            return getattr(self, role)
        except AttributeError:
            raise KeyError(f"family {self.name!r} has no role {role!r}; roles: {', '.join(ROLES)}") from None


def _family(name: str, **roles: str) -> MaterialFamily:
    missing = [r for r in ROLES if r not in roles]
    if missing:
        raise ValueError(f"family {name} missing roles: {missing}")
    return MaterialFamily(name=name, **roles)


FAMILIES: dict[str, MaterialFamily] = {}


def _register(family: MaterialFamily) -> MaterialFamily:
    FAMILIES[family.name] = family
    return family


_register(_family(
    "UNSTABLE_CASTLE",
    base="deepslate_bricks",
    accent="polished_blackstone_bricks",
    trim="obsidian",
    cracked="cracked_deepslate_bricks",
    mossy="mossy_stone_bricks",
    stair="deepslate_brick_stairs",
    slab="deepslate_brick_slab",
    wall="deepslate_brick_wall",
    pillar="polished_blackstone_pillar",
    roof="polished_blackstone_slab",
    glass="tinted_glass",
    light="lantern",
    rubble="cobbled_deepslate",
    wood="dark_oak_planks",
    wood_stair="dark_oak_stairs",
    wood_slab="dark_oak_slab",
))

_register(_family(
    "DEEPSLATE_OBSIDIAN",
    base="cobbled_deepslate",
    accent="deepslate_bricks",
    trim="obsidian",
    cracked="cracked_deepslate_tiles",
    mossy="mossy_cobblestone",
    stair="cobbled_deepslate_stairs",
    slab="cobbled_deepslate_slab",
    wall="cobbled_deepslate_wall",
    pillar="polished_deepslate",
    roof="deepslate_tile_slab",
    glass="tinted_glass",
    light="soul_lantern",
    rubble="cobbled_deepslate",
    wood="dark_oak_planks",
    wood_stair="dark_oak_stairs",
    wood_slab="dark_oak_slab",
))

_register(_family(
    "STONE_RUIN",
    base="stone_bricks",
    accent="cobblestone",
    trim="chiseled_stone_bricks",
    cracked="cracked_stone_bricks",
    mossy="mossy_stone_bricks",
    stair="stone_brick_stairs",
    slab="stone_brick_slab",
    wall="stone_brick_wall",
    pillar="quartz_pillar",
    roof="cobblestone_slab",
    glass="glass",
    light="lantern",
    rubble="cobblestone",
    wood="oak_planks",
    wood_stair="oak_stairs",
    wood_slab="oak_slab",
))

_register(_family(
    "OVERGROWN_TEMPLE",
    base="stone_bricks",
    accent="mossy_stone_bricks",
    trim="chiseled_stone_bricks",
    cracked="cracked_stone_bricks",
    mossy="moss_block",
    stair="stone_brick_stairs",
    slab="stone_brick_slab",
    wall="stone_brick_wall",
    pillar="quartz_pillar",
    roof="mossy_cobblestone_slab",
    glass="glass_pane",
    light="lantern",
    rubble="mossy_cobblestone",
    wood="jungle_planks",
    wood_stair="jungle_stairs",
    wood_slab="jungle_slab",
))

_register(_family(
    "SPRUCE_MEDIEVAL",
    base="spruce_planks",
    accent="spruce_log",
    trim="dark_oak_log",
    cracked="cobblestone",
    mossy="mossy_cobblestone",
    stair="spruce_stairs",
    slab="spruce_slab",
    wall="cobblestone_wall",
    pillar="spruce_log",
    roof="deepslate_tile_slab",
    glass="glass_pane",
    light="lantern",
    rubble="cobblestone",
    wood="dark_oak_planks",
    wood_stair="dark_oak_stairs",
    wood_slab="dark_oak_slab",
))


def get_family(name: str) -> MaterialFamily:
    key = name.upper()
    if key not in FAMILIES:
        raise KeyError(f"unknown material family {name!r}; known: {', '.join(sorted(FAMILIES))}")
    return FAMILIES[key]


def short(material: str) -> str:
    """Strip the minecraft: namespace for suffix/prefix tests."""
    return material.split(":", 1)[-1] if ":" in material else material
