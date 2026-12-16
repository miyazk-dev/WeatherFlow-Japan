#!/usr/bin/env python3
"""Convert JMA GIS polygon archive into compact offline index. No GPS input or network access."""
import gzip, json, math, struct, sys, zipfile
from collections import Counter

archive, hierarchy, output=sys.argv[1:]
jma=json.load(open(hierarchy))
classes=jma['class20s']
offices=jma['offices']
regions=jma['class10s']
mid=jma['class15s']

def remove_deviation(points,tol=0.002): # WGS84 deg, approximately 0.22 km
    a=points[0]; out=[a]; last=points[-1]; ts=tol**2
    # Pre-prune very close points, then Douglas–Peucker with stack, preserving both endpoints.
    for p in points[1:-1]:
        if (a[0]-p[0])**2+(a[1]-p[1])**2 > ts/5:
            out.append(p); a=p
    out.append(last); points=out
    keep={0,len(points)-1}; queue=[(0,len(points)-1)]
    while queue:
        i,j=queue.pop()
        a,b=points[i],points[j]
        dx,dy=b[0]-a[0],b[1]-a[1]; mag=dx*dx+dy*dy
        peak=-1; maxd=ts
        for k in range(i+1,j):
            x,y=points[k][0]-a[0],points[k][1]-a[1]
            t=max(0.,min(1.,(x*dx+y*dy)/mag)) if mag else 0.
            d=(x-t*dx)**2+(y-t*dy)**2
            if d>maxd: peak=k; maxd=d
        if peak>=0:
            keep.add(peak); queue.extend([(i,peak),(peak,j)])
    p=[points[k] for k in sorted(keep)]
    return p[:-1] if p[-1] == p[0] else p

def chain(code):
    e=classes.get(code)
    if not e:
        return None
    cl15=e['parent']
    cl10=mid.get(cl15,{}).get('parent',cl15)
    office=regions.get(cl10,{}).get('parent','')
    return (office,cl10,e['name'],offices[office]['name'],regions[cl10]['name']) if office in offices else None

def write_utf(f,s):
    b=s.encode()
    f.write(struct.pack('>H',len(b)));f.write(b)

report=Counter()
z=zipfile.ZipFile(archive)
dbf=z.read(next(n for n in z.namelist() if n.endswith('.dbf')))
data=z.open(next(n for n in z.namelist() if n.endswith('.shp')))
count, starts, width=struct.unpack_from('<IHH',dbf,4)
data.read(100)
marks=set()
with gzip.GzipFile(output,'wb',mtime=0) as f:
    f.write(b'WFJP2')
    for index in range(count):
        idx=starts+index*width
        city=dbf[idx+1:idx+8].decode('ascii').strip()
        header=data.read(8)
        if not header: break
        n,size=struct.unpack('>ii',header)
        while n<index+1:
            data.read(size*2)
            n,size=struct.unpack('>ii',data.read(8))
        assert n==index+1,(index,n)
        record=data.read(size*2)
        loc=chain(city)
        if not loc: marks.add(city); report['unmapped']+=1;continue
        if len(record)<44: continue
        kind,xmin,ymin,xmax,ymax,parts,points=struct.unpack_from('<i4dii',record)
        assert kind==5,kind
        offsets=list(struct.unpack_from('<'+'i'*parts,record,44))+[points]
        coords=44+4*parts
        rings=[]
        for j in range(parts):
            pts=list(struct.iter_unpack('<dd',memoryview(record)[coords+offsets[j]*16:coords+offsets[j+1]*16]))
            if len(pts)<4: continue
            p=remove_deviation(pts)
            # Keep even very small populated island components via bounding rectangle.
            if len(p)<3:
                xs=[x for x,y in pts]; ys=[y for x,y in pts]; bounds=min(xs),min(ys),max(xs),max(ys)
                if max(bounds[2]-bounds[0],bounds[3]-bounds[1])<0.01: continue
                p=[bounds[:2],(bounds[2],bounds[1]),bounds[2:],(bounds[0],bounds[3])]
            rings.append(p)
        if not rings: continue
        for text in (city,*loc):
            write_utf(f,text)
        f.write(struct.pack('>H',len(rings)))
        for p in rings:
            report['points']+=len(p)
            f.write(struct.pack('>H',len(p)))
            for x,y in p:
                f.write(struct.pack('>ii',round(x*10000),round(y*10000)))
        report['records']+=1
    write_utf(f,'')
print(report,sorted(marks))
