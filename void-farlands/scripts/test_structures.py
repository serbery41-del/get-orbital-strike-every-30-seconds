#!/usr/bin/env python3
"""Validate generated vanilla-only architecture and safe server-side adaptations."""
import unittest
from pathlib import Path
from nbt_templates import load
ROOT=Path(__file__).resolve().parents[1]/'src/main/resources/data/voidfarlands/structure'
class ArchitectureTests(unittest.TestCase):
    def test_all_templates_are_safe(self):
        files=list(ROOT.glob('*.nbt')); self.assertEqual(18,len(files))
        for path in files:
            with self.subTest(template=path.name):
                d=load(path);self.assertFalse(d['entities']);self.assertGreater(len(d['blocks']),1000)
                self.assertTrue(any('nbt' in b for b in d['blocks']),path.name)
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
    def test_variants_have_different_layouts(self):
        for name in ['farlands_monolith','farlands_spire','void_sanctum','ruined_bridge','suspended_monolith','loot_vault']:
            versions=[load(ROOT/(name+suffix+'.nbt')) for suffix in ('','_fractured','_arcane')]
            states=[]
            for d in versions:
                palette=d['palette']
                states.append({tuple(b['pos']):str(palette[b['state']]) for b in d['blocks']})
            self.assertNotEqual(states[0],states[1]);self.assertNotEqual(states[0],states[2]);self.assertNotEqual(states[1],states[2])
    def test_large_balanced_loot_pools(self):
        import json
        folder=ROOT.parent/'loot_table/chests'
        for name in ['farlands_monolith','farlands_spire','void_sanctum','loot_vault','ruined_bridge','suspended_monolith','cartographer_cache','reality_surge']:
            table=json.loads((folder/(name+'.json')).read_text())
            common=table['pools'][0]['entries'];names={e['name'] for e in common}
            self.assertGreater(len(names),50)
            self.assertNotIn('minecraft:netherite_spear',names)
            self.assertNotIn('minecraft:diamond',names)
            rare=table['pools'][2]
            self.assertEqual(1,rare['rolls'])
            self.assertTrue(any(e.get('type')=='minecraft:empty' and e['weight']>=100 for e in rare['entries']))
            pearl=next(e for e in common if e['name']=='minecraft:ender_pearl')
            self.assertEqual(1,pearl['weight'])

    def test_architectural_details_exist(self):
        for name in ['void_sanctum','ruined_bridge','farlands_monolith','farlands_spire']:
            d=load(ROOT/(name+'.nbt'))
            self.assertTrue(any('stairs' in b['Name'] for b in d['palette']),name)
        vault=load(ROOT/'loot_vault.nbt')
        names={b['Name'] for b in vault['palette']}
        self.assertTrue({'minecraft:bookshelf','minecraft:purple_stained_glass','minecraft:chest'}<=names)
if __name__=='__main__':unittest.main()
