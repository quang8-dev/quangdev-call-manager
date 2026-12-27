"""Sinh icon PNG (dien thoai xanh navy/vang) cho ban clone moi chua co file nhi phan."""
from PIL import Image, ImageDraw
import math, pathlib
S = 432
img = Image.new('RGB', (S, S), (13, 38, 76))
d = ImageDraw.Draw(img)
d.ellipse([S*0.08, S*0.08, S*0.92, S*0.92], outline=(245, 176, 35), width=int(S*0.045))
cx = cy = S/2
d.arc([cx-S*0.30, cy-S*0.30, cx+S*0.30, cy+S*0.30], start=115, end=335,
      fill=(255, 255, 255), width=int(S*0.13))
for ang in (115, 335):
    x = cx + S*0.30*math.cos(math.radians(ang)); y = cy + S*0.30*math.sin(math.radians(ang))
    r = S*0.085
    d.rounded_rectangle([x-r, y-r*0.7, x+r, y+r*0.7], radius=r*0.5, fill=(255, 255, 255))
dest = pathlib.Path(__file__).parent.parent / 'app/src/main/res/mipmap-xxxhdpi/ic_launcher.png'
dest.parent.mkdir(parents=True, exist_ok=True)
img.save(dest)
print('icon ->', dest)
