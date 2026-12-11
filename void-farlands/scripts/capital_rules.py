"""Source machinery must keep its original block ID AND all authored state properties."""
REDSTONE_BLOCKS={
    'redstone_wire','redstone_block','redstone_ore','deepslate_redstone_ore',
    'redstone_torch','redstone_wall_torch','redstone_lamp','repeater','comparator',
    'piston','sticky_piston','piston_head','moving_piston','observer','hopper',
    'dispenser','dropper','lever','target','note_block','tripwire','tripwire_hook',
    'rail','powered_rail','detector_rail','activator_rail','daylight_detector','tnt',
    'slime_block','honey_block','chest','trapped_chest','barrel','lectern',
    'chiseled_bookshelf','composter','brewing_stand','furnace','blast_furnace','smoker',
    'crafter','calibrated_sculk_sensor','sculk_sensor','sculk_shrieker','lightning_rod',
    'copper_bulb','exposed_copper_bulb','weathered_copper_bulb','oxidized_copper_bulb',
    'waxed_copper_bulb','waxed_exposed_copper_bulb','waxed_weathered_copper_bulb','waxed_oxidized_copper_bulb',
}
def is_redstone(name):
    n=name.removeprefix('minecraft:')
    return n in REDSTONE_BLOCKS or n.endswith(('_button','_pressure_plate','_door','_trapdoor','_fence_gate','_lightning_rod'))
