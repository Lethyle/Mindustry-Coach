from pathlib import Path
import re,sys
root=Path("tools/engine")
raw=Path("runtime/engineAudit")
case=raw/sys.argv[1]/"caseLab"
text=(case/'result.txt').read_text(errors='replace')
if 'LAB DONE' not in text or (case/'err.txt').stat().st_size: raise ValueError('incomplete')
lines=[x for x in text.splitlines() if x.startswith(('LAB ','[I] LIVE ','[I] ARRIVED ','[I] GATE '))]
matched=(case/'FlowEstimate.java').exists()
dest=root/('matched.txt' if matched else 'measurements.txt')
assert sum(l.startswith("LAB TIME ") for l in lines)==140
assert sum(l.startswith("LAB WINDOW ") for l in lines)==84
assert sum(l.startswith("[I] LIVE ") for l in lines)==63
for l in lines:
    v=l.split()
    if l.startswith('LAB TIME '):
        assert v[17]==v[18] and (int(v[3])>=8 or v[17]==v[20]),v
    if l.startswith('LAB MICRO '):
        assert v[4:7]==v[7:10] and v[10]=='0',v
    if l.startswith('LAB RAW ') or l.startswith('LAB FILLED '):
        assert v[7]==v[8],v
for l in lines:
    if l.startswith('LAB WINDOW '):
        v=l.split()
        assert int(v[7])==0 and v[5]==v[6],v[:9]
    if l.startswith('LAB EDGE '):
        v=l.split()
        assert v[8]==v[9], v
for name in ['TIME','CASE','WINDOW','MICRO','POOL','RAW','FILLED','CACHE','EDGE']:
    print(name,len([l for l in lines if l.startswith('LAB '+name+' ')]))
dest.write_text('\n'.join(lines)+'\n')
if not matched:
    (root/'sources.sha256').write_text((case/'hashes.txt').read_text())
