#!/usr/bin/env python3
"""Optional exact exported-capital map preview; numpy + Pillow, no game textures."""
from pathlib import Path
import gzip,json
import numpy as np
from PIL import Image,ImageDraw,ImageFont
ROOT=Path(__file__).resolve().parents[1]
A=ROOT/'src/main/resources/assets/voidfarlands/capital'
def main():
 m=json.loads((A/'manifest.json').read_text());w,h,d=m['size'];mx,_,mz=m['min'];p=m['palette'];air=next(i for i,b in enumerate(p) if b['Name']=='minecraft:air')
 heights=np.zeros((d,w),dtype=np.int16);top=np.zeros((d,w),dtype=np.int16);caves=top.copy()
 for path in A.glob('*.bin.gz'):
  cx,cz=map(int,path.name.removesuffix('.bin.gz').split('_'));sx=cx*16-mx;sz=cz*16-mz
  a=np.frombuffer(gzip.decompress(path.read_bytes()),dtype='>u2').reshape(h,16,16);valid=(a!=air)&(a!=65535)
  y=h-1-np.argmax(valid[::-1],axis=0);blocks=np.take_along_axis(a,y[None],axis=0)[0]
  x0=max(0,sx);x1=min(w,sx+16);z0=max(0,sz);z1=min(d,sz+16);src=(slice(z0-sz,z1-sz),slice(x0-sx,x1-sx));dst=(slice(z0,z1),slice(x0,x1))
  heights[dst]=y[src];top[dst]=blocks[src];caves[dst]=a[42][src]
 colors=[]
 for b in p:
  n=b['Name'];c=(118,89,133)
  if 'air' in n:c=(12,9,24)
  elif 'end_stone' in n:c=(185,185,133)
  elif any(v in n for v in ['blackstone','obsidian']):c=(42,34,60)
  elif 'purpur' in n:c=(160,103,179)
  elif 'lantern' in n:c=(188,255,237)
  elif 'glass' in n:c=(96,53,130)
  elif 'amethyst' in n:c=(152,85,222)
  colors.append(c)
 lut=np.array(colors,dtype=np.uint8);shade=np.clip(.75+(heights-np.roll(heights,1,axis=0))*.025,.5,1.4)
 surface=(lut[top]*shade[:,:,None]).clip(0,255).astype(np.uint8)
 image=Image.new('RGB',(1800,1050),(12,9,24));draw=ImageDraw.Draw(image)
 font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',21);title=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',36)
 draw.text((32,20),'NULL CAPITAL / END-THEMED LANDMARK',font=title,fill=(235,220,247))
 draw.text((32,70),'Exact exported block geometry • top-down map, not an in-game screenshot',font=font,fill=(178,164,200))
 for x,data,label in [(32,surface,'SURFACE / FULL-SIZE CITY'),(920,lut[caves],'CAVE DUNGEONS / Y=42 CROSS-SECTION')]:
  im=Image.fromarray(data);im.thumbnail((850,850));image.paste(im,(x,125));draw.text((x,985),label,font=font,fill=(219,200,238))
 image.save(ROOT/'previews/capital-overview.png')
if __name__=='__main__':main()
