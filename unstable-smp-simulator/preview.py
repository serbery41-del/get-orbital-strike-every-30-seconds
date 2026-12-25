"""Top-down and depth-slice previews sampled from actual generated block arrays."""
import numpy as np
from PIL import Image,ImageDraw,ImageFont
from map_model import HEIGHT,BOTTOM,MIN

def render(model,path):
    colors=[]
    for s in model.palette:
        c=(113,100,105)
        if 'air' in s:c=(9,15,26)
        elif 'water' in s or 'bubble_column' in s:c=(22,77,116)
        elif 'ice' in s:c=(134,213,237)
        elif 'obsidian' in s:c=(59,29,83)
        elif any(b in s for b in ['blackstone','basalt','deepslate']):c=(60,59,71)
        elif any(b in s for b in ['quartz','white_wool']):c=(226,221,207)
        elif 'glass' in s:c=(104,183,202)
        elif 'gold' in s:c=(234,185,62)
        elif 'wood' in s or 'planks' in s or 'log' in s or 'fence' in s:c=(125,85,49)
        elif 'magma' in s or 'netherrack' in s:c=(134,48,31)
        elif 'chest' in s:c=(255,170,41)
        elif 'gravel' in s or 'sand' in s:c=(117,119,116)
        colors.append(c)
    a=model.a;lut=np.array(colors,dtype=np.uint8);height=np.zeros((512,512),dtype=np.int16);top=height.copy()
    for y in range(HEIGHT):
        if y+BOTTOM>=160:break # Show battle terrain, lobby separately marked.
        mask=np.asarray(a[y])!=0;height[mask]=y;top[mask]=np.asarray(a[y])[mask]
    shade=np.clip(.9+(height-np.roll(height,1,axis=0))*.035,.6,1.35)
    rgb=np.clip(lut[top]*shade[:,:,None],0,255).astype(np.uint8)
    im=Image.new('RGB',(1300,900),(12,17,28));d=ImageDraw.Draw(im);font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',19);title=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',27)
    d.text((26,20),'WRAITH ISLAND & THE GREAT SEA',font=title,fill=(235,231,216));d.text((26,59),'Original recreation from specifications • exact generated block map',font=font,fill=(155,175,193))
    im.paste(Image.fromarray(rgb).resize((760,760)),(26,105))
    labels=['1  Gothic fortress + hidden crypt','2  Great Sea / ice flanks / wrecks','3  Shattered obsidian sky-bridge','4  Law outpost + three galleons','5  70-block crater / badlands','6  Glass observation citadel Y=175']
    for i,label in enumerate(labels):d.text((815,130+i*48),label,font=font,fill=(217,213,199))
    # Exact vertical section through Z=0, showing deep ocean, fortress, bridge and lobby.
    cross=lut[np.asarray(a[:,256,:])][::-1];cross=Image.fromarray(cross).resize((460,245));im.paste(cross,(815,470));d.text((815,730),'Z=0 vertical section (Y -64 to 207)',font=font,fill=(169,191,207))
    d.text((815,785),'No downloaded map assets or textures.',font=font,fill=(169,191,207));im.save(path)
