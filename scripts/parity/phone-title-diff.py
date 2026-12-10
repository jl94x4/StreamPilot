import json,sys
d=json.load(open(sys.argv[1],encoding='utf-8'))
k,p=d['kotlin'],d['page']
def walk(a,b,path,out):
    if isinstance(a,dict) and isinstance(b,dict):
        for key in sorted(set(a)|set(b)):
            if key not in a: out.append(f'{path}.{key} missing in kotlin (page={str(b[key])[:80]})')
            elif key not in b: out.append(f'{path}.{key} extra in kotlin ({str(a[key])[:80]})')
            else: walk(a[key],b[key],f'{path}.{key}',out)
    elif isinstance(a,list) and isinstance(b,list):
        if len(a)!=len(b): out.append(f'{path} length kotlin={len(a)} page={len(b)}')
        for i,(x,y) in enumerate(zip(a,b)): walk(x,y,f'{path}[{i}]',out)
    elif a!=b:
        out.append(f'{path} kotlin={str(a)[:90]!r} page={str(b)[:90]!r}')
out=[]; walk(k,p,'$',out)
import re
out=[re.sub(r'X-Plex-Token=[A-Za-z0-9_-]+','X-Plex-Token=T',o) for o in out]
print(len(out)); print('\n'.join(out[:40]))
