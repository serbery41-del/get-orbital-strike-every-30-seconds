"""Small synthetic SCHEMA test fixtures only; never production war loadouts."""
import base64,io,json,tempfile,unittest,zipfile
from pathlib import Path
import nbtlib as n
from import_kits_from_zip import item,slot_name,spec,run,encode_item

class ImporterTests(unittest.TestCase):
    def test_slot_mapping(self):
        self.assertEqual(slot_name(36),'armor.feet');self.assertEqual(slot_name(39),'armor.head');self.assertEqual(slot_name(40),'weapon.offhand')
        self.assertEqual(slot_name(35),'inventory.26');self.assertEqual(slot_name(26,True),'enderchest.26')
        self.assertEqual(len({slot_name(i) for i in range(41)}|{slot_name(i,True) for i in range(27)}),68)
        with self.assertRaises(ValueError):slot_name(41)
    def test_multiline_books_are_one_command(self):
        notes=[];it=item({'id':'minecraft:written_book','count':1,'components':{'minecraft:written_book_content':{'title':{'raw':'Schema test'},'author':'Test','pages':[{'raw':'First line\nSecond line\tTabbed'}]}}},'test',notes)
        command=spec(it);self.assertNotIn('\n',command);self.assertNotIn('\t',command);self.assertIn('\\n',command)
        self.assertIn('First line\nSecond line',str(it['components']['minecraft:written_book_content']['pages'][0]['raw']))
    def test_typed_nbt_preserved(self):
        original=n.Compound({'id':n.String('minecraft:stone'),'count':n.Int(1),'components':n.Compound({'minecraft:custom_data':n.Compound({'flag':n.Byte(1),'array':n.IntArray([1,2,3])})})})
        restored=item(encode_item(original),'test',[])
        self.assertIsInstance(restored['components']['minecraft:custom_data']['flag'],n.Byte)
        self.assertIsInstance(restored['components']['minecraft:custom_data']['array'],n.IntArray)
        self.assertEqual(restored.snbt(),original.snbt())
    def test_unknown_fields_rejected_and_paths_not_extracted(self):
        with tempfile.TemporaryDirectory() as t:
            p=Path(t);archive=p/'source.zip'
            with zipfile.ZipFile(archive,'w') as z:
                z.writestr('../../SpokeSchemaTest.json',json.dumps({'0':{'id':'minecraft:stone','count':1},'mystery':42}))
                z.writestr('ignored.icon.json','{}')
            kits,report=run(archive,p/'output',p/'pack')
            self.assertEqual(kits,{})
            self.assertEqual(len(report['rejected']),1);self.assertIn('Unmapped root fields',report['rejected'][0]['error'])
            self.assertEqual(len(report['icons_ignored']),1);self.assertFalse((p/'SpokeSchemaTest.json').exists())
if __name__=='__main__':unittest.main()
