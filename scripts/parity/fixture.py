import json, re, sys
src, name = sys.argv[1], sys.argv[2]
d = json.load(open(src, encoding='utf-8'))
text = json.dumps(d, ensure_ascii=False)
for i, s in enumerate(d.get('servers') or [d['server']], 1):
    host = re.sub(r'^https?://', '', s['uri']).split(':')[0]
    text = text.replace(s['uri'], f'http://server-{i}.test:32400').replace(host, f'server-{i}.test')
    text = text.replace(s['id'], f'id-{i}')
open(f'plex-client/android/app/src/test/resources/fixtures/{name}.json', 'w', encoding='utf-8').write(json.dumps(json.loads(text), ensure_ascii=False, indent=1))
print('ok', name, len(text))
