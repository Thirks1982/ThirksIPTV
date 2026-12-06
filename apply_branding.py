"""Apply supplied launcher resources to the existing manifest without replacing other settings."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET
mf = Path('app/src/main/AndroidManifest.xml')
s = mf.read_text()
m = re.search(r'<application\b[^>]*>', s)
if not m:
    raise SystemExit('No application element found; manifest unchanged')
tag = m.group(0)
for attr, val in [('android:icon','@mipmap/ic_launcher'), ('android:roundIcon','@mipmap/ic_launcher_round'), ('android:banner','@drawable/banner')]:
    pattern = r'\b' + re.escape(attr) + r'\s*=\s*([\"\']).*?\1'
    if re.search(pattern, tag):
        tag = re.sub(pattern, lambda _: f'{attr}="{val}"', tag)
    else:
        tag = tag.replace('<application', f'<application {attr}="{val}"', 1)
updated = s[:m.start()] + tag + s[m.end():]
ET.fromstring(updated)
mf.write_text(updated)
print('Launcher branding applied; existing manifest settings retained.')
