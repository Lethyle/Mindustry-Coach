from pathlib import Path
from statistics import median,mean
import re,sys
root=Path("runtime/engineAudit")
p=Path(sys.argv[1]) if len(sys.argv)>1 else sorted(root.glob("20*/caseLab/result.txt"))[-1]
s=p.read_text(errors='replace')
def rows(name):return [r.split() for r in re.findall(r'LAB '+name+r' (.*)',s)]
def data(name,label):return [list(map(float,x[1:])) for x in rows(name) if x[0]==label]
def mae(a,i,j):return round(mean(abs(x[i]-x[j]) for x in a),5)
def summary(a):
    return [round(median(r[i] for r in a)/div,4) for i,div in enumerate([1]+[1e6]*8+[1024]*5+[60]*2+[1e6,60]) if i]
cases=rows("CASE")[:12]
tot=[];t=[];rev=[];construction=[]
for label,*info in cases:
    a=data("TIME",label)
    tt=[x for x in a if x[0]<8]
    if not tt:continue
    t+=tt
    edges=data("EDGE",label)
    for x in edges:
        x[3]*=60;x[4]*=60
    b=[x for x in edges if x[0]==0]
    construction.extend(x for x in edges if x[0]==9);tot+=b;rev.extend(x for x in edges if x[0]==8)
    print(label,info,len(b),summary(tt),[round(mae(b,i,5)/60,5) for i in [3,4,6,7]])
print('median',summary(t))
for a in [tot,rev,construction]:
    if not a:continue
    print(len(a),sum(x[5]==0 for x in a),[(round(mae(a,i,5)/60,5),round(max(abs(x[i]-x[5]) for x in a)/60,5),sum(x[i]>3 and x[5]==0 for x in a)) for i in [3,4,6,7]])
print("divergent exact all",sum(float(x[6])!=float(x[7]) for x in rows("EDGE")))
for w in range(1,5):
    a=data("POOL",str(w))
    if a: print(w,median(x[0]/1e6 for x in a),sum(x[1] for x in a)*1e9/sum(x[0] for x in a))
for i in range(4):
    a=[x for x in rows("SEARCH") if x[1]==str(i) and x[0] in '012']
    if a:print('plan',i,[median(int(re.search(k+r'=(\d+)'," ".join(x))[1])/1000 for x in a) for k in ['total','flow','coverage','wait']],set(x[-1] for x in a))
live=[list(map(float,r.split())) for r in re.findall(r'LIVE (.*)',s)]
for x in live:
    b=next(y for y in data("EDGE","P3") if y[0]==0 and y[1:3]==x[:2])
    x.extend([b[5]/60,b[7]/60])
if live:print("LIVE",len(live),[mae(live,i,3) for i in (2,4,5,6)])
a=[[int(i)/1e6 for i in r] for r in rows("CACHE") if len(r)==5]
if a:print("cache", [median(x[i] for x in a) for i in range(4)], sorted(x[0]+x[2] for x in a))
for n in (16,64,128):
    a=data("RAW",str(n))
    if a:print("native",n,[median(x[i] for x in a) for i in range(7)])
for i in range(4):
    a=[x for x in rows("RANK") if x[0]=='0' and x[1]==str(i)]
    if a:print("extra",i,sum(float(x[-2]) for x in a)/1e6)
if live:print("max",*[max(abs(x[i]-x[3]) for x in live) for i in (2,4,5,6)])
for i in range(12):
    a=[x for x in data("EDGE","P"+str(i)) if x[0]==0]
    if a:print("L",i,len(a),sum(x[5]==0 for x in a),round(mean(abs(x[3]-x[5]/60) for x in a),4),round(mean(abs(x[4]-x[5]/60) for x in a),4))
print("p95",*[sorted(x[i] for x in t)[int(.95*len(t))]/1e6 for i in (1,3,6,8)])
