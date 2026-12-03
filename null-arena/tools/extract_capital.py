#!/usr/bin/env python3
"""Extract the whole above-ground capital from the user-supplied capture.

Requires Python 3, nbtlib and numpy. Coordinates are inclusive of MIN and exclusive
of MAX, in Litematica's positive-minimum block-array coordinates (Y, Z, X). The
capture includes other buildings, terrain, data above build height, entities and
block-entity inventories; none of those are intentionally copied.
"""
import argparse
import copy
import gzip
import math
import pathlib
import struct
import time

import nbtlib
import numpy as np
from nbtlib import Compound, Int, List, Long, LongArray, String

# Keep the whole capital and its roads; cut the capture below ground and empty sky.
X0, X1 = 0, 348
Y0, Y1 = 4, 230
Z0, Z1 = 0, 348
AIR = {'air', 'cave_air', 'void_air', 'structure_void'}
NATURAL = {'stone', 'andesite', 'diorite', 'granite', 'dirt', 'grass_block',
           'coarse_dirt', 'podzol', 'gravel', 'sand', 'red_sand', 'tuff',
           'calcite', 'clay', 'bedrock', 'water', 'lava'}
UNSAFE = {'command_block', 'chain_command_block', 'repeating_command_block',
          'structure_block', 'jigsaw', 'spawner', 'trial_spawner', 'vault'}


def recolor(state):
    """Return a plain compound; preserve shape/state for matching block families."""
    name = str(state['Name'])
    short = name.split(':', 1)[-1]
    props = {str(k): str(v) for k, v in state.get('Properties', {}).items()}
    if short in AIR or short in UNSAFE or short.endswith('_ore'):
        return {'Name': 'minecraft:air'}
    # Blue variants of dyed blocks generally have the same block-state properties.
    if short.startswith('black_'):
        if short == 'black_concrete_powder':
            return {'Name': 'minecraft:blue_concrete'}  # gravity must not destroy the build
        short = 'blue_' + short[len('black_'):]
    elif 'blackstone' in short or 'deepslate' in short or short in {'basalt', 'smooth_basalt'}:
        if short.endswith('_button'):
            short = 'warped_button'
        elif short.endswith('_pressure_plate'):
            short = 'warped_pressure_plate'
        elif short.endswith('_stairs'):
            short = 'prismarine_brick_stairs'
            props = {k: v for k, v in props.items() if k in {'facing', 'half', 'shape', 'waterlogged'}}
        elif short.endswith('_slab'):
            short = 'prismarine_brick_slab'
            props = {k: v for k, v in props.items() if k in {'type', 'waterlogged'}}
        elif short.endswith('_wall'):
            short = 'prismarine_wall'
            props = {k: v for k, v in props.items() if k in {'east', 'west', 'north', 'south', 'up', 'waterlogged'}}
        else:
            short = 'dark_prismarine' if 'blackstone' in short or short in {'deepslate', 'basalt', 'smooth_basalt'} else 'prismarine_bricks'
            props = {}
    result = {'Name': 'minecraft:' + short}
    if props:
        result['Properties'] = props
    return result


def decode(words, count, bits):
    packed = np.asarray(words, dtype=np.int64).view(np.uint64)
    result = np.empty(count, dtype=np.uint16)
    mask = np.uint64((1 << bits) - 1)
    for start in range(0, count, 1_000_000):
        end = min(count, start + 1_000_000)
        index = np.arange(start, end, dtype=np.uint64)
        bit = index * bits
        pos, shift = bit // 64, bit % 64
        values = packed[pos] >> shift
        cross = shift + bits > 64
        values[cross] |= packed[pos[cross] + 1] << (64 - shift[cross])
        result[start:end] = (values & mask).astype(np.uint16)
    return result


def encode(values, bits):
    count = len(values)
    output = np.zeros((count * bits + 63) // 64, dtype=np.uint64)
    for start in range(0, count, 1_000_000):
        end = min(count, start + 1_000_000)
        index = np.arange(start, end, dtype=np.uint64)
        bit = index * bits
        pos, shift = bit // 64, bit % 64
        vals = values[start:end].astype(np.uint64)
        np.bitwise_or.at(output, pos, vals << shift)
        cross = shift + bits > 64
        np.bitwise_or.at(output, pos[cross] + 1, vals[cross] >> (64 - shift[cross]))
    return output.view(np.int64)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('input', type=pathlib.Path)
    parser.add_argument('output', type=pathlib.Path)
    parser.add_argument('--resource', type=pathlib.Path, help='also write a server template resource')
    args = parser.parse_args()
    src = nbtlib.load(args.input, gzipped=True)
    if len(src['Regions']) != 1:
        raise ValueError('Expected the supplied single-region capture')
    region = next(iter(src['Regions'].values()))
    size = region['Size']
    x, y, z = (abs(int(size[k])) for k in ('x', 'y', 'z'))
    if (x, y, z) != (348, 333, 348):
        raise ValueError('Unexpected source dimensions; refusing to apply these crop coordinates')
    original_palette = region['BlockStatePalette']
    bits = max(2, (len(original_palette) - 1).bit_length())
    decoded = decode(region['BlockStates'], x * y * z, bits).reshape(y, z, x)
    crop = decoded[Y0:Y1, Z0:Z1, X0:X1].copy()
    # Remove natural cave material from the lowest layers without removing stone
    # from above-ground houses, pathways and interiors.
    natural_ids = [i for i, block in enumerate(original_palette)
                   if str(block['Name']).split(':')[-1] in NATURAL]
    low = crop[:6]
    low[np.isin(low, natural_ids)] = 0

    # Rebuild palette and collapse removed materials into palette entry 0 (air).
    palette = [{'Name': 'minecraft:air'}]
    lookup = {('minecraft:air', ()): 0}
    replacements = np.zeros(len(original_palette), dtype=np.uint16)
    for i, state in enumerate(original_palette):
        new = recolor(state)
        key = (new['Name'], tuple(sorted(new.get('Properties', {}).items())))
        if key not in lookup:
            lookup[key] = len(palette)
            palette.append(new)
        replacements[i] = lookup[key]
    crop = replacements[crop]
    used = np.unique(crop)
    compact = np.zeros(len(palette), dtype=np.uint16)
    compact[used] = np.arange(len(used), dtype=np.uint16)
    crop = compact[crop]
    palette = [palette[i] for i in used]
    assert palette[0]['Name'] == 'minecraft:air'
    packed = encode(crop.ravel(), max(2, (len(palette) - 1).bit_length()))
    # Verify the exact array roundtrip, including indices crossing word boundaries.
    assert np.array_equal(decode(packed, crop.size, max(2, (len(palette) - 1).bit_length())), crop.ravel())
    dim = {'x': X1-X0, 'y': Y1-Y0, 'z': Z1-Z0}
    def pos(d): return Compound({k: Int(v) for k, v in d.items()})
    tag_palette = List[Compound]([Compound({'Name': String(p['Name']), **({'Properties': Compound({k: String(v) for k,v in p['Properties'].items()})} if 'Properties' in p else {})}) for p in palette])
    now = int(time.time()*1000)
    root = nbtlib.File({
        'MinecraftDataVersion': copy.deepcopy(src['MinecraftDataVersion']),
        'Version': copy.deepcopy(src['Version']),
        'SubVersion': copy.deepcopy(src['SubVersion']),
        'Metadata': Compound({'Name': String('Blue NULL Capital'),
            'Author': String(str(src['Metadata'].get('Author', 'Unknown')) + ' / Null Arena crop and recolor'),
            'Description': String('Full above-ground capital; lower cave layers, entities and block entity data removed.'),
            'RegionCount': Int(1), 'TotalVolume': Int(crop.size), 'TotalBlocks': Int(np.count_nonzero(crop)),
            'TimeCreated': Long(now), 'TimeModified': Long(now), 'EnclosingSize': pos(dim)}),
        'Regions': Compound({'Capital': Compound({'Position': pos({'x':0, 'y':0, 'z':0}),
            'Size': pos(dim), 'BlockStatePalette': tag_palette, 'BlockStates': LongArray(packed),
            'TileEntities': List[Compound](), 'Entities': List[Compound](),
            'PendingBlockTicks': List[Compound](), 'PendingFluidTicks': List[Compound]()})})
    }, gzipped=True)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    root.save(args.output)
    check = nbtlib.load(args.output, gzipped=True)
    assert int(check['Metadata']['TotalBlocks']) == int(np.count_nonzero(crop))
    if args.resource:
        args.resource.parent.mkdir(parents=True, exist_ok=True)
        def utf(out, text):
            raw = text.encode('utf-8')
            if len(raw) > 65535 or not raw.isascii():
                raise ValueError('Resource strings must be short ASCII')
            out.write(struct.pack('>H', len(raw)))
            out.write(raw)
        with gzip.open(args.resource, 'wb', compresslevel=9) as out:
            out.write(b'NAC1')
            out.write(struct.pack('>IIII', dim['x'], dim['y'], dim['z'], len(palette)))
            for state in palette:
                utf(out, state['Name'])
                props = state.get('Properties', {})
                out.write(struct.pack('>H', len(props)))
                for key, value in sorted(props.items()):
                    utf(out, key)
                    utf(out, value)
            out.write(crop.astype('>u2', copy=False).tobytes())
    print('Wrote', args.output, 'dimensions', dim, 'blocks', np.count_nonzero(crop),
          'palette', len(palette), 'source data version', src['MinecraftDataVersion'])


if __name__ == '__main__':
    main()
