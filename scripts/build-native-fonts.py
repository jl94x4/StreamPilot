"""Convert the app's web fonts (woff2) to ttf instances the native Android views can load.
Output: plex-client/android/app/src/main/assets/native-fonts/<family>-<weight>.ttf + index.json
Run: python scripts/build-native-fonts.py
"""
import io, json, os, sys
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

SRC = os.path.join('plex-client', 'fonts')
OUT = os.path.join('plex-client', 'android', 'app', 'src', 'main', 'assets', 'native-fonts')
WEIGHTS = [400, 500, 600, 700, 800]

# family key -> either 'variable:<file>' or {weight: file}
FAMILIES = {
    'inter': 'inter-variable', 'roboto': 'roboto-variable',
    'circular': {400: 'circular-400', 500: 'circular-500', 700: 'circular-700', 900: 'circular-900'},
    'plexsans': {400: 'plexsans-400', 500: 'plexsans-500', 600: 'plexsans-600', 700: 'plexsans-700'},
    'dmsans': {400: 'dmsans-400', 500: 'dmsans-500', 600: 'dmsans-600', 700: 'dmsans-700'},
}

def load(name):
    path = os.path.join(SRC, name + '.woff2')
    f = TTFont(path if os.path.exists(path) else os.path.join(SRC, name + '.ttf'))
    f.flavor = None
    return f

def save(font, path):
    buf = io.BytesIO()
    font.save(buf)
    with open(path, 'wb') as fh:
        fh.write(buf.getvalue())

def main():
    os.makedirs(OUT, exist_ok=True)
    index = {}
    for fam, spec in FAMILIES.items():
        weights = []
        if isinstance(spec, dict):
            for w, name in spec.items():
                save(load(name), os.path.join(OUT, f'{fam}-{w}.ttf'))
                weights.append(w)
        else:
            for w in WEIGHTS:
                font = load(spec)
                axes = {a.axisTag: a for a in font['fvar'].axes} if 'fvar' in font else {}
                if 'wght' in axes:
                    a = axes['wght']
                    use = max(a.minValue, min(a.maxValue, w))
                    inst = instancer.instantiateVariableFont(font, {'wght': use}, inplace=False)
                else:
                    inst = font
                save(inst, os.path.join(OUT, f'{fam}-{w}.ttf'))
                weights.append(w)
        index[fam] = sorted(weights)
        print(fam, index[fam])
    with open(os.path.join(OUT, 'index.json'), 'w') as fh:
        json.dump(index, fh)
    total = sum(os.path.getsize(os.path.join(OUT, f)) for f in os.listdir(OUT))
    print('total KB', total // 1024)

if __name__ == '__main__':
    main()
