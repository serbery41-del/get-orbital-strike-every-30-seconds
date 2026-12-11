#!/usr/bin/env python3
"""Validate every imported capital chunk; stdlib only, bounded memory, no Minecraft install."""
import array,collections,gzip,hashlib,json,sys,unittest
from pathlib import Path
from capital_rules import is_redstone
from convert_capital import themed
ROOT=Path(__file__).resolve().parents[1]
ASSETS=ROOT/'src/main/resources/assets/voidfarlands/capital'
class CapitalTests(unittest.TestCase):
    def test_complete_safe_coordinate_locked_build(self):
        m=json.loads((ASSETS/'manifest.json').read_text());palette=m['palette']
        self.assertEqual([1094,384,1098],m['size']);self.assertEqual([20000,300000],m['center'])
        self.assertEqual([19453,0,299451],m['min']);self.assertEqual(4900,m['chunk_count'])
        self.assertEqual(4900,len(list(ASSETS.glob('*.bin.gz'))))
        self.assertEqual(hashlib.sha256((ROOT/'structures/capital/original.litematic').read_bytes()).hexdigest(),m['source_sha256'])
        names={e['Name'].removeprefix('minecraft:') for e in palette}
        self.assertTrue(all(e['Name'].startswith('minecraft:') for e in palette))
        self.assertFalse(any(n.endswith('_ore') and n not in {'redstone_ore','deepslate_redstone_ore'} for n in names))
        self.assertTrue(names.isdisjoint({'stone','deepslate','dirt','grass_block','water','lava','spawner','trial_spawner','vault','end_portal','end_portal_frame','chest_minecart'}))
        self.assertTrue({'purpur_block','end_stone','end_stone_bricks','obsidian','chest','ladder','sea_lantern'}<=names)
        actual=collections.Counter();chests=[]
        for name,sha in m['sha256'].items():
            data=(ASSETS/name).read_bytes();self.assertEqual(sha,hashlib.sha256(data).hexdigest(),name)
            raw=gzip.decompress(data);self.assertEqual(16*16*384*2,len(raw),name)
            indices=array.array('H');indices.frombytes(raw)
            if sys.byteorder=='little':indices.byteswap()
            counts=collections.Counter(indices);self.assertTrue(all(i==65535 or i<len(palette) for i in counts),name)
            actual.update(counts)
            cx,cz=map(int,name.removesuffix('.bin.gz').split('_'))
            for x,y,z in m['dungeon_chests']:
                if (x>>4,z>>4)==(cx,cz):
                    code=indices[y*256+(z%16)*16+(x%16)]
                    self.assertEqual('minecraft:chest',palette[code]['Name']);chests.append([x,y,z])
            for x,y,z,expected in m['redstone_probes']:
                if (x>>4,z>>4)==(cx,cz):
                    self.assertEqual(expected,indices[y*256+(z%16)*16+x%16])
        self.assertEqual({int(k):v for k,v in m['counts'].items()},dict(actual))
        self.assertEqual(1094*1098*384,sum(v for k,v in actual.items() if k!=65535))
        self.assertEqual(sorted(m['dungeon_chests']),sorted(chests));self.assertEqual(49,len(chests))
        self.assertGreater(sum(v for k,v in actual.items() if k!=65535 and palette[k]['Name']!='minecraft:air'),150_000_000)
        print('CAPITAL_ASSET_TESTS: 4900 chunks, full volume, all hashes, safe palette, 49 finite chests verified')
    def test_redstone_is_unchanged_and_chat_is_silent(self):
        m=json.loads((ASSETS/'manifest.json').read_text())
        for state in m['palette']:
            if is_redstone(state['Name']):self.assertEqual(state,themed(state))
        original={'Name':'minecraft:redstone_wire','Properties':{'north':'side','south':'up','east':'none','west':'side','power':'12'}}
        self.assertEqual(original,themed(original))
        original={'Name':'minecraft:oak_door','Properties':{'half':'upper','facing':'west','hinge':'right','open':'false','powered':'true'}}
        self.assertEqual(original,themed(original))
        self.assertGreater(sum(m['redstone_counts'].values()),1000)
        for code,count in m['redstone_counts'].items():
            self.assertTrue(is_redstone(m['palette'][int(code)]['Name']))
            self.assertGreaterEqual(int(m['counts'][code]),count)
        for path in (ROOT/'src/main/java').rglob('*.java'):
            text=path.read_text()
            for forbidden in ['displayClientMessage(', 'sendSystemMessage(', 'broadcastSystemMessage(']:
                self.assertNotIn(forbidden,text,path.name)

    def test_loot_and_worldgen_wiring(self):
        d=ROOT/'src/main/resources/data/voidfarlands'
        loot=json.loads((d/'loot_table/chests/capital_pvp.json').read_text())
        text=json.dumps(loot);self.assertIn('minecraft:golden_apple',text);self.assertIn('minecraft:strength',text)
        self.assertNotIn('minecraft:netherite',text)
        for name in ['diamond_sword','diamond_axe','diamond_spear','diamond_chestplate','diamond_leggings','diamond_boots','diamond_helmet','breeze_rod','splash_potion']:
            self.assertIn('minecraft:'+name,text)
        apples=loot['pools'][-1];self.assertEqual(1,apples['rolls'])
        empty,apple=apples['entries'];self.assertEqual('minecraft:empty',empty['type'])
        self.assertEqual('minecraft:enchanted_golden_apple',apple['name'])
        self.assertEqual(0.025,apple['weight']/(apple['weight']+empty['weight']))
        self.assertNotIn('functions',apple) # Exactly one apple, not a stack.
        self.assertEqual(1,text.count('minecraft:enchanted_golden_apple'))
        dimension=json.loads((d/'dimension_type/under_end.json').read_text());self.assertEqual(384,dimension['height'])
        feature=json.loads((d/'worldgen/placed_feature/null_capital.json').read_text());self.assertEqual([],feature['placement'])
        biome=json.loads((d/'worldgen/biome/void_islands.json').read_text());self.assertEqual(['voidfarlands:null_capital'],biome['features'][-1])
if __name__=='__main__':unittest.main()
