#!/usr/bin/env python3
"""Validate generated vanilla-only architecture and safe server-side adaptations."""
import unittest
from pathlib import Path
from nbt_templates import load
ROOT=Path(__file__).resolve().parents[1]/'src/main/resources/data/voidfarlands/structure'
class ArchitectureTests(unittest.TestCase):
    def test_all_templates_are_safe(self):
        files=list(ROOT.glob('*.nbt')); self.assertEqual(6,len(files))
        for path in files:
            with self.subTest(template=path.name):
                d=load(path);self.assertFalse(d['entities']);self.assertGreater(len(d['blocks']),1000)
                palette=d['palette'];self.assertGreater(len(palette),5)
                names={entry['Name'] for entry in palette}
                self.assertTrue(all(n.startswith('minecraft:') for n in names))
                self.assertTrue(names.isdisjoint({'minecraft:jigsaw','minecraft:spawner','minecraft:command_block','minecraft:lava','minecraft:water','minecraft:redstone_wire','minecraft:dispenser'}))
                for b in d['blocks']:
                    self.assertTrue(all(0<=x<d['size'][i] for i,x in enumerate(b['pos'])))
                    self.assertLess(b['state'],len(palette))
                    if 'nbt' in b:
                        self.assertEqual('minecraft:chest',b['nbt']['id'])
                        self.assertTrue(b['nbt']['LootTable'].startswith('voidfarlands:chests/'))
                if path.name.startswith('farlands'):
                    self.assertLessEqual(d['size'][0],15);self.assertLessEqual(d['size'][2],15)
                    self.assertLess(d['size'][1],128)
    def test_architectural_details_exist(self):
        for name in ['void_sanctum','ruined_bridge','farlands_monolith','farlands_spire']:
            d=load(ROOT/(name+'.nbt'))
            self.assertTrue(any('stairs' in b['Name'] for b in d['palette']),name)
        vault=load(ROOT/'loot_vault.nbt')
        names={b['Name'] for b in vault['palette']}
        self.assertTrue({'minecraft:bookshelf','minecraft:purple_stained_glass','minecraft:chest'}<=names)
if __name__=='__main__':unittest.main()
