# Regenerates plex-client/android/app/src/main/baseline-prof.txt from a release APK. Usage:
#   unzip the release APK classes*.dex, run build-tools dexdump on each into one file, then: python scripts/gen-baseline-profile.py dump.txt plex-client/android/app/src/main/baseline-prof.txt
import re,sys
txt=open(sys.argv[1],encoding='utf-8',errors='ignore').read()
rx=re.compile(r"#\d+\s+: \(in (Lcom/servermanagerportal/mediaplayer/[^;]*;)\)\s+name\s+: '([^']+)'\s+type\s+: '([^']+)'")
rules=set()
for cls,name,sig in rx.findall(txt):
    short=cls.split('/')[-1]
    if short.startswith(('Phone','Owp')): continue
    
    if sig.startswith("("): rules.add("HSP%s->%s%s"%(cls,name,sig))
    rules.add(cls)
out=["# Baseline profile: the TV app's own code is compiled ahead of time on install instead of being interpreted on the first launches",
"# (start-up, Home scrolling, Live TV, playback). Generated from the release dex with dexdump; H hot, S startup, P post-startup."]
cl=sorted(r for r in rules if r.startswith('L') and not r.startswith('HSP'))
me=sorted(r for r in rules if r.startswith('HSP'))
open(sys.argv[2],'w',newline='\n').write("\n".join(out+me+cl)+"\n")
print(len(me),len(cl))
