"""Resume tandas de logcat de la app de prueba (lineas ARPrueba) y los avisos de ARCore. Uso: python -I resumen_tandas.py <log>..."""
import re, sys, statistics as st
def n(x): return float(x.replace(",","."))
for ruta in sys.argv[1:]:
    L=[l for l in open(ruta,encoding="utf-8",errors="replace") if "ARPrueba" in l and " t=" in l]
    d=[]
    for l in L:
        m=re.search(r"t=(\d+)s estado=(\w+).*?puntos=(\d+) planos=(\d+)/(\d+).*?hitPlano=(\d+).*?difTs=(-?[\d,\.]+)ms",l)
        if m: d.append((int(m[1]),m[2],int(m[3]),int(m[4]),int(m[5]),int(m[6]),n(m[7])))
    tr=[x for x in d if x[1]=="TRACKING"]
    dif=[x[6] for x in tr]
    # planos seguidos: primer segundo con >=1 plano
    pl=next((x[0] for x in d if x[3]>0),None)
    full=open(ruta,encoding="utf-8",errors="replace").read()
    reset=full.count("VIO_RESET"); retry=full.count("VIO_INITIALIZE_RETRY"); insuf=full.count("INSUFFICIENT_LIGHT")
    des=re.findall(r"DESYNC[^\n]*?(-?\d+\.\d+)\s*ms",full)
    print(f"{ruta.split('/')[-1]:14} s={len(d)} tracking={len(tr)} puntos(med)={st.median(x[2] for x in d):.0f} planos(med)={st.median(x[3] for x in d):.0f} planos_max={max(x[4] for x in d)} hits(med)={st.median(x[5] for x in d):.0f} 1erPlano={pl}s difTs med={st.median(dif):+.1f} [{min(dif):+.1f},{max(dif):+.1f}] VIO_RESET={reset} RETRY={retry} POCA_LUZ={insuf} DESYNC_n={len(des)} DESYNC_med={st.median(map(float,des)) if des else 'n/d'}")
