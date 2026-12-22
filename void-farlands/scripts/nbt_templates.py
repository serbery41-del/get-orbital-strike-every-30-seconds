"""Small dependency-free Java NBT reader for pinned architectural source templates."""
import gzip
import io
import struct

def load(path):
    data=path.read_bytes()
    if data[:2]==b'\x1f\x8b': data=gzip.decompress(data)
    stream=io.BytesIO(data)
    def number(fmt):
        return struct.unpack('>'+fmt,stream.read(struct.calcsize('>'+fmt)))[0]
    def string(): return stream.read(number('H')).decode('utf-8')
    def value(t):
        if t in (1,2,3,4,5,6): return number({1:'b',2:'h',3:'i',4:'q',5:'f',6:'d'}[t])
        if t==7: return stream.read(number('i'))
        if t==8: return string()
        if t==9:
            child=number('B');return [value(child) for _ in range(number('i'))]
        if t==10:
            result={}
            while True:
                child=number('B')
                if not child: return result
                name=string();result[name]=value(child)
        if t in (11,12): return [number('i' if t==11 else 'q') for _ in range(number('i'))]
        raise ValueError('Unknown NBT tag '+str(t))
    assert number('B')==10
    string()
    return value(10)
