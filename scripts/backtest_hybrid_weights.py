#!/usr/bin/env python3
"""Point-in-time 1404 backtest for baseline Hunter, hybrid Hunter v1 and COSMOS.
Uses only TSETMC SQLite data; no network calls or live Codal look-ahead.
"""
import argparse, csv, json, math, sqlite3
from bisect import bisect_right
from collections import defaultdict
from datetime import date
from pathlib import Path
from statistics import mean, pstdev

START, END = "2025-03-21", "2026-03-20"
DATA_END = "2026-12-15"
CLAMP = lambda x,a,b: max(a,min(b,x))

def avg(a): return sum(a)/len(a) if a else 0.0
def sd(a): return pstdev(a) if len(a)>1 else 0.0
def pct(a,b): return (a/b-1)*100 if b else 0.0
def logrets(p): return [math.log(p[i]/p[i-1]) for i in range(1,len(p)) if p[i]>0 and p[i-1]>0]

def rsi(a,p=14):
    g=l=0.0
    for i in range(1,len(a)):
        d=a[i]-a[i-1]; k=i if i<=p else p
        g+=(max(d,0)-g)/k; l+=(max(-d,0)-l)/k
    return 100*g/(g+l) if g+l else 50.0

def hurst(x):
    xs=[]; ys=[]
    for lag in (2,4,8,12):
        z=[sum(x[i:i+lag]) for i in range(max(0,len(x)-lag))]
        v=sd(z)
        if v>0: xs.append(math.log(lag)); ys.append(math.log(v))
    if len(xs)<2: return .5
    xm,ym=avg(xs),avg(ys)
    den=sum((v-xm)**2 for v in xs)
    return CLAMP(sum((xs[i]-xm)*(ys[i]-ym) for i in range(len(xs)))/den if den else .5,.1,.95)

def entropy(x):
    if len(x)<10: return .5
    s=sd(x) or 1.0; bins=[0]*5
    for v in x:
        z=v/s; k=0 if z< -1.2 else 1 if z<-.4 else 2 if z<=.4 else 3 if z<=1.2 else 4
        bins[k]+=1
    n=len(x)
    return -sum((c/n)*math.log(c/n) for c in bins if c)/math.log(5)

def fractal(p):
    if len(p)<3: return 1.5
    s=sd(p) or 1.0
    a=[(i,(v-p[0])/s) for i,v in enumerate(p)]
    length=sum(math.hypot(a[i][0]-a[i-1][0],a[i][1]-a[i-1][1]) for i in range(1,len(a)))
    diam=max(math.hypot(x-a[0][0],y-a[0][1]) for x,y in a)
    if not length or not diam: return 1.5
    n=len(a)
    return CLAMP(math.log10(n)/(math.log10(n)+math.log10(diam/length)),1,2)

def hmm(rets,vols,vrs):
    if len(rets)<15: return .33,.33,.34
    trans=((.86,.10,.04),(.08,.86,.06),(.05,.12,.83))
    emit=((.25,.10,.40,.25),(.55,.05,.10,.30),(.05,.55,.10,.30))
    a=[.34,.33,.33]
    for i in range(max(0,len(rets)-24),len(rets)):
        v=vols[i] or sd(rets) or .01; r=rets[i]; vr=vrs[i] or 1
        o=0 if r>v*.35 and vr>1.15 else 2 if r< -v*.35 and vr>1.15 else 1 if abs(r)<v*.25 else 3
        b=[emit[j][o]*sum(a[k]*trans[k][j] for k in range(3)) for j in range(3)]
        q=sum(b) or 1; a=[x/q for x in b]
    return a[0],a[1],a[2]

def pearson(a,b):
    n=min(len(a),len(b))
    if n<8:return 0
    x,y=a[-n:],b[-n:]; mx,my=avg(x),avg(y)
    dx=sum((v-mx)**2 for v in x); dy=sum((v-my)**2 for v in y)
    return sum((x[i]-mx)*(y[i]-my) for i in range(n))/math.sqrt(dx*dy) if dx and dy else 0

def read_db(path):
    con=sqlite3.connect(f"file:{Path(path).resolve()}?mode=ro",uri=True)
    con.row_factory=sqlite3.Row
    inst={}
    for r in con.execute("SELECT ins_code,symbol,market,sector_code,sector_name,total_shares FROM instruments"):
        inst[str(r["ins_code"])]=dict(symbol=r["symbol"],market=r["market"],sector=str(r["sector_code"] or ""),shares=float(r["total_shares"] or 0))
    # Only current common-equity classifications are used to exclude derivatives; classification is a snapshot.
    prices=defaultdict(list)
    q=con.execute("""SELECT ins_code,date,open,high,low,close,last,volume,value
                     FROM daily_prices WHERE date BETWEEN '2024-01-01' AND '2026-06-30'
                     ORDER BY ins_code,date""")
    for r in q:
        code=str(r["ins_code"]); meta=inst.get(code)
        if not meta: continue
        m=(meta["market"] or "").lower()
        if any(t in m for t in ("مشتقه","اختیار","آتی","derivative","option")): continue
        prices[code].append((r["date"],float(r["open"] or 0),float(r["high"] or 0),float(r["low"] or 0),float(r["close"] or 0),float(r["last"] or 0),int(r["volume"] or 0),int(r["value"] or 0)))
    adj=defaultdict(list)
    for r in con.execute("SELECT ins_code,date,adjusted_close,unadjusted_close FROM price_adjustments WHERE date<='2026-06-30' ORDER BY ins_code,date"):
        u=float(r["unadjusted_close"] or 0); a=float(r["adjusted_close"] or 0)
        if u>0 and a>0: adj[str(r["ins_code"])].append((r["date"],a/u))
    clients={}
    for r in con.execute("SELECT ins_code,date,buy_i_volume,sell_i_volume,buy_i_count,sell_i_count FROM client_types WHERE date BETWEEN '2025-03-21' AND '2026-06-30'"):
        clients[(str(r["ins_code"]),r["date"])]=(int(r["buy_i_volume"] or 0),int(r["sell_i_volume"] or 0),int(r["buy_i_count"] or 0),int(r["sell_i_count"] or 0))
    con.close()
    sessions=sorted({x[0] for rows in prices.values() for x in rows if x[0]>=START and x[0]<=END and x[6]>0})
    return inst,prices,adj,clients,sessions

def adjustment_prefix(events):
    dates=[]; pref=[0.0]
    for d,ratio in events:
        dates.append(d); pref.append(pref[-1]+math.log(ratio))
    return dates,pref

def factor(dates,pref,from_date,to_date):
    # Corporate-action adjustment applied to historical entry prices for events after entry through exit.
    a=bisect_right(dates,from_date); b=bisect_right(dates,to_date)
    return math.exp(pref[b]-pref[a])

def main():
    global START, END
    ap=argparse.ArgumentParser()
    ap.add_argument("--db",required=True); ap.add_argument("--out",default="reports")
    ap.add_argument("--start",default=START); ap.add_argument("--end",default=END)
    ap.add_argument("--variant",default="full")
    ap.add_argument("--weights",default=None,help="JSON positive weights for every component")
    args=ap.parse_args(); START, END = args.start, args.end
    out=Path(args.out); out.mkdir(parents=True,exist_ok=True)
    inst,prices,adj,clients,sessions=read_db(args.db)
    series={}; events={}
    for code,rows in prices.items():
        ev=adjustment_prefix(adj.get(code,[])); events[code]=ev
        series[code]=rows
    ix={code:{r[0]:i for i,r in enumerate(rows)} for code,rows in series.items()}
    sigs=[]; daily_counts=[]
    # 1404 default UI configuration: Hunter 1-4 weeks, medium risk, all modes; COSMOS top 60.
    for day_i,day in enumerate(sessions):
        if not (START<=day<=END): continue
        cross=[]
        for code,rows in series.items():
            j=ix[code].get(day)
            if j is None or j<24: continue
            row=rows[j]
            if row[6]<=0 or row[4]<=0 or row[2]<=0 or row[3]<=0: continue
            meta=inst[code]
            cap=meta["shares"]*row[4]
            if cap<=0: continue
            evd,pref=events[code]
            cutoff=bisect_right(evd,day)
            hist=rows[max(0,j-109):j+1]
            adjhist=[]
            for z in hist:
                k=bisect_right(evd,z[0])
                f=math.exp(pref[cutoff]-pref[k])
                adjhist.append((z[0],z[1]*f,z[2]*f,z[3]*f,z[4]*f,z[5]*f,z[6],z[7]))
            cl=[z[4] for z in adjhist if z[4]>0]
            if len(cl)<45: continue
            now=adjhist[-1][5] or adjhist[-1][4]
            cross.append(dict(code=code,symbol=meta["symbol"],j=j,row=row,cap=cap,now=now,cl=cl,adjhist=adjhist,score=0,prob=0,gap=0,volratio=0,vol20=0))
        if not cross: continue
        # The live COSMOS scanner ranks the market-watch universe by market cap and analyzes only its top 60.
        cosmos_uni=sorted(cross,key=lambda x:x["cap"],reverse=True)[:60]
        for x in cosmos_uni:
            adjhist=x["adjhist"]; cl=x["cl"]; now=x["now"]
            rr=logrets(cl)
            volratio=avg([z[6] for z in adjhist[-5:]])/(avg([z[6] for z in adjhist[-25:-5]]) or 1)
            high60=max(z[2] for z in adjhist[-60:])
            gap=(1-now/high60)*100 if high60>0 else 0
            rv=rr[-24:]
            vols=[sd(rv[max(0,i-19):i+1]) or .01 for i in range(len(rv))]
            vrs=[]
            for i in range(len(rv)):
                k=max(0,len(adjhist)-len(rv)+i)
                vrs.append(adjhist[k][6]/(avg([z[6] for z in adjhist[max(0,k-20):k]]) or 1))
            h=hurst(rr[-80:]); e=entropy(rr[-40:]); fd=fractal(cl[-30:])
            reg=hmm(rv,vols,vrs)
            mom=CLAMP(50+pct(now,cl[-6])*2+pct(now,cl[-21])*1.1,0,100)
            volscore=CLAMP(50+(volratio-1)*24,0,100)
            breakout=CLAMP(100-max(0,gap)*9-max(0,-gap)*4,0,100)
            fractscore=CLAMP(50+(h-.5)*130-(h-.76)*170 if h>.76 else 50+(h-.5)*130,0,100)
            entropyscore=CLAMP((1-e)*100,0,100)
            flow=50.0
            score=CLAMP(mom*.16+volscore*.11+flow*.14+breakout*.14+fractscore*.08+entropyscore*.08+(reg[1]*100)*.12+50*.09+50*.08,0,100)
            prob=100/(1+math.exp(-(score-50)/11))
            vol20=sd(rr[-20:])*math.sqrt(5)*100
            discovery=gap>=.3 and gap<=8 and volratio>=1.15 and score>=54
            x.update(rr=rr,volratio=volratio,gap=gap,score=score,prob=prob,vol20=vol20,discovery=discovery,flow=flow,h=h,e=e,fd=fd,reg=reg)
        # Network stage: current code computes peers against the same scanned universe (the OR true condition includes all).
        # To reproduce its actual top-60 universe, calculate network on the 60 largest market-cap rows.
        cosmos_uni=sorted(cross,key=lambda x:x["cap"],reverse=True)[:60]
        # Current COSMOS requests ClientType only for the 24 highest preliminary scores.
        for x in sorted(cosmos_uni,key=lambda z:z["score"],reverse=True)[:24]:
            ct=clients.get((x["code"],day))
            if ct and (ct[0]+ct[1])>0:
                x["flow"]=CLAMP(50+((ct[0]-ct[1])/(ct[0]+ct[1]))*50,0,100)
            x["score"]=CLAMP(x["score"]-50*.14+x["flow"]*.14,0,100)
        for x in cosmos_uni:
            peers=[]
            for y in cosmos_uni:
                if y is x: continue
                if pearson(x["rr"][-20:],y["rr"][-20:])>.25: peers.append(y["rr"] and pct(y["now"],y["cl"][-21]) or 0)
            x["network"]=CLAMP(50+avg(peers)*4,0,100) if peers else 50
            x["score"]=CLAMP(x["score"]-50*.09+x["network"]*.09,0,100)
            x["prob"]=100/(1+math.exp(-(x["score"]-50)/11))
            x["discovery"]=x["gap"]>=.3 and x["gap"]<=8 and x["volratio"]>=1.15 and x["score"]>=54
        cosmos_rank=sorted(cosmos_uni,key=lambda x:x["score"],reverse=True)
        for x in cosmos_rank[:30]:
            sigs.append(make_signal("COSMOS",day,x,5,5, x["vol20"]))
        # Hunter: default medium risk, horizon m=20, all mode.
        hunt=[]
        for x in cross:
            ah=x["adjhist"][-100:]
            if len(ah)<25: continue
            p=[z[4] for z in ah]; L=len(p); now=ah[-1][5] or ah[-1][4]
            res=max(z[2] for z in ah[L-24:L-4])
            base=all(z[2]<=res*1.005 for z in ah[L-4:L-1])
            vol=ah[-1][6]/(avg([z[6] for z in ah[-21:-1]]) or 1)
            R=rsi(p); past=min(rsi(p[:len(p)-i]) for i in range(10))
            high=max(z[2] for z in ah[-60:]); peak=max(z[2] for z in ah[-51:-1])
            gap=(1-now/peak)*100 if peak else 999
            x["gap"]=gap; x["volratio"]=vol; x["vol20"]=0
            zone=0<=gap<=7; up=-3<=gap<0
            near=now>=res*.93
            broke=now>=res*1.02
            back=now<=high*.9 and past<40 and R>past and p[-1]>avg(p[-5:])
            if x["cap"]<2e11 or not (near or back or zone): continue
            ct=clients.get((x["code"],day)); money=0; power=None
            if ct:
                bi,si,bc,sc=ct
                money=(bi-si)*now/1e10
                if bc>0 and sc>0 and si>0: power=(bi/bc)/(si/sc)
            if near or zone or up or money>0:
                rank=(10 if zone else 0)+(2 if money>0 else 0)+min(vol,3)+(1 if near else 0)+(1 if broke else 0)
                hunt.append(dict(x=x,rank=rank,near=near,zone=zone,up=up,back=back,broke=broke,base=base,vol=vol,money=money,power=power,R=R,now=now,res=res))
        hunt.sort(key=lambda z:z["rank"],reverse=True)
        # Baseline Hunter is retained unchanged for an apples-to-apples comparison.
        for hrow in hunt[:35]:
            x=hrow["x"]
            confirmed=bool(hrow["broke"] and hrow["base"] and hrow["vol"]>=1.5 and hrow["money"]>0 and hrow["power"] is not None and hrow["power"]>1)
            sigs.append(make_signal("HUNT_CONFIRMED" if confirmed else "HUNT_WATCH",day,x,5,5,None,extra={"rank":hrow["rank"],"confirmed":confirmed,"gap":hrow["x"]["gap"],"money_billion_toman":hrow["money"],"buyer_power":hrow["power"],"vol_ratio":hrow["vol"],"stop_native_pct":5}))
        # Hybrid Hunter v1: point-in-time technical/flow composite. Missing historical fundamentals
        # are explicitly neutral (50), never backfilled from today's disclosures.
        hybrid=[]
        market_returns=[pct(z["now"],z["cl"][-21]) for z in cross if len(z["cl"])>=21 and z["cl"][-21]>0]
        market_mom=avg(market_returns)
        for hrow in hunt:
            x=hrow["x"]; ah=x["adjhist"]; p=[z[4] for z in ah]; now=hrow["now"]
            # 20-session relative strength against the same-day eligible universe.
            rs=pct(now,p[-21]) if len(p)>=21 and p[-21]>0 else 0
            rs_score=CLAMP(50+(rs-market_mom)*5,0,100)
            flow_score=50.0
            ct=clients.get((x["code"],day))
            if ct and ct[0]+ct[1]>0:
                flow_score=CLAMP(50+(ct[0]-ct[1])/(ct[0]+ct[1])*50,0,100)
            if hrow["power"] is not None:
                flow_score=CLAMP(flow_score+CLAMP((hrow["power"]-1)*12,-20,20),0,100)
            vol_score=CLAMP(50+(math.log(max(hrow["vol"],.05))*28),0,100)
            # Resistance breakout quality: proximity is not treated as a confirmed breakout.
            res=hrow["res"]
            breakout_score=CLAMP(50+(now/res-1)*500,0,100) if res>0 else 50
            rsi_value=rsi(p)
            ema12=avg(p[-12:]); ema26=avg(p[-26:])
            macd_score=CLAMP(50+(ema12/ema26-1)*900,0,100) if ema26>0 else 50
            momentum_score=CLAMP((rsi_value-30)*2.5,0,100)*.5+macd_score*.5
            # Ichimoku proxy from available OHLC: price vs cloud midpoint and conversion/base lines.
            tenkan=(max(z[2] for z in ah[-9:])+min(z[3] for z in ah[-9:]))/2
            kijun=(max(z[2] for z in ah[-26:])+min(z[3] for z in ah[-26:]))/2
            span_a=(tenkan+kijun)/2
            span_b=(max(z[2] for z in ah[-52:])+min(z[3] for z in ah[-52:]))/2
            cloud_top=max(span_a,span_b)
            ichi_score=CLAMP(50+(now/cloud_top-1)*350,0,100) if cloud_top>0 else 50
            value_now=ah[-1][7]
            value_avg=avg([z[7] for z in ah[-21:-1]])
            value_score=CLAMP(50+(value_now/(value_avg or 1)-1)*25,0,100)
            fundamental_score=50.0  # No point-in-time Codal history in this dataset.
            weights={"flow":.20,"volume":.15,"relative_strength":.15,"breakout":.15,
                     "rsi_macd":.10,"ichimoku":.10,"turnover":.10,"fundamental":.05}
            if args.weights:
                supplied=json.loads(args.weights)
                if set(supplied)!=set(weights):
                    raise ValueError("Weights must specify every component exactly")
                weights={k:float(supplied[k]) for k in weights}
                if any(v<=0 for v in weights.values()):
                    raise ValueError("Every component weight must be strictly positive")
                total=sum(weights.values())
                weights={k:v/total for k,v in weights.items()}
            elif args.variant.startswith("no_"):
                omitted=args.variant[3:]
                if omitted not in weights: raise ValueError("Unknown ablation variant: "+args.variant)
                weights[omitted]=0.0
            components={"flow":flow_score,"volume":vol_score,"relative_strength":rs_score,
                "breakout":breakout_score,"rsi_macd":momentum_score,"ichimoku":ichi_score,
                "turnover":value_score,"fundamental":fundamental_score}
            total_weight=sum(weights.values())
            composite=sum(components[k]*weights[k] for k in weights)/total_weight
            hrow["hybrid_score"]=composite
            hrow["hybrid_parts"]={"flow":round(flow_score,2),"volume":round(vol_score,2),
                "relative_strength":round(rs_score,2),"breakout":round(breakout_score,2),
                "rsi_macd":round(momentum_score,2),"ichimoku":round(ichi_score,2),
                "turnover":round(value_score,2),"fundamental_neutral":50.0}
            hybrid.append(hrow)
        hybrid.sort(key=lambda z:z["hybrid_score"],reverse=True)
        for hrow in hybrid[:35]:
            x=hrow["x"]
            confirmed=bool(hrow["broke"] and hrow["base"] and hrow["vol"]>=1.5 and
                           hrow["money"]>0 and hrow["power"] is not None and hrow["power"]>1)
            sigs.append(make_signal("HUNT_HYBRID_V1",day,x,5,5,None,extra={
                "hybrid_score":round(hrow["hybrid_score"],3),"hybrid_components":hrow["hybrid_parts"],
                "confirmed":confirmed,"money_billion_toman":hrow["money"],
                "buyer_power":hrow["power"],"vol_ratio":hrow["vol"],
                "resistance":hrow["res"],"stop_native_pct":5}))
        daily_counts.append({"date":day,"universe":len(cross),"cosmos60":len(cosmos_uni),"cosmos30":min(30,len(cosmos_rank)),"hunt_top35":min(35,len(hunt)),"hunt_confirmed":sum(1 for z in hunt[:35] if z["broke"] and z["base"] and z["vol"]>=1.5 and z["money"]>0 and z["power"] is not None and z["power"]>1)})
    # Evaluate every pick from next trading session, including beyond end of 1404.
    by_code={c:rows for c,rows in series.items()}
    outcomes=[]
    for s in sigs:
        code=s["code"]; rows=by_code[code]; j=ix[code].get(s["date"])
        if j is None or j+1>=len(rows): continue
        evd,pref=events[code]
        traded=[r for r in rows[j+1:] if r[6]>0 and r[1]>0 and r[2]>0 and r[3]>0]
        if not traded: continue
        entryrow=traded[0]
        entry=entryrow[1]
        for horizon in (10,30):
            future=traded[:horizon]
            if len(future)<horizon: continue
            exitrow=future[-1]; exitpx=exitrow[4]
            adj_entry=entry*factor(evd,pref,entryrow[0],exitrow[0])
            ret=pct(exitpx,adj_entry)
            # Symmetric +5/-5 barrier overlay for apples-to-apples. SL wins ambiguous same-day bars.
            tp=adj_entry*1.05; sl=adj_entry*.95; result="TIMEOUT"; hitday=None
            for rrw in future:
                f=factor(evd,pref,entryrow[0],rrw[0]); hi=rrw[2]*f; lo=rrw[3]*f
                if lo<=sl and hi>=tp: result="SL_AMBIGUOUS_SL_FIRST"; hitday=rrw[0]; break
                if lo<=sl: result="SL"; hitday=rrw[0]; break
                if hi>=tp: result="TP"; hitday=rrw[0]; break
            mfe=max((r[2]*factor(evd,pref,entryrow[0],r[0])/adj_entry-1)*100 for r in future)
            mae=min((r[3]*factor(evd,pref,entryrow[0],r[0])/adj_entry-1)*100 for r in future)
            native="NA"; native_target=native_stop=None
            if s["strategy"]=="COSMOS":
                v=s["vol20"]; native_target=CLAMP(v*1.6,5,12); native_stop=CLAMP(v,3.5,7)
                nt=adj_entry*(1+native_target/100); ns=adj_entry*(1-native_stop/100); native="TIMEOUT"
                for rrw in future:
                    f=factor(evd,pref,entryrow[0],rrw[0]); hi=rrw[2]*f; lo=rrw[3]*f
                    if lo<=ns and hi>=nt: native="SL_AMBIGUOUS_SL_FIRST"; break
                    if lo<=ns: native="SL"; break
                    if hi>=nt: native="TP"; break
            outcomes.append({**s,"horizon":horizon,"entry_date":entryrow[0],"entry":entry,"exit_date":exitrow[0],"exit":exitpx,"return_pct":ret,"mfe_pct":mfe,"mae_pct":mae,"barrier_5_5":result,"barrier_hit_date":hitday,"cosmos_native":native,"cosmos_tp_pct":native_target,"cosmos_sl_pct":native_stop})
    # Summary with overlap and symbol-day counts explicit.
    metrics=[]
    groups=defaultdict(list)
    for o in outcomes: groups[(o["strategy"],o["horizon"])].append(o)
    for (strategy,horizon),rows in sorted(groups.items()):
        n=len(rows); wins=sum(x["return_pct"]>0 for x in rows); tp=sum(x["barrier_5_5"]=="TP" for x in rows); sl=sum(x["barrier_5_5"].startswith("SL") for x in rows)
        m={"strategy":strategy,"horizon_sessions":horizon,"n":n,"positive_return_pct":round(wins/n*100,2) if n else None,"mean_return_pct":round(avg([x["return_pct"] for x in rows]),3) if n else None,"median_return_pct":round(sorted(x["return_pct"] for x in rows)[n//2],3) if n else None,"mean_mfe_pct":round(avg([x["mfe_pct"] for x in rows]),3) if n else None,"mean_mae_pct":round(avg([x["mae_pct"] for x in rows]),3) if n else None,"tp_before_sl_5_5_pct":round(tp/(tp+sl)*100,2) if tp+sl else None,"tp_count":tp,"sl_count":sl,"timeout_count":sum(x["barrier_5_5"]=="TIMEOUT" for x in rows),"sl_first_ambiguous_count":sum(x["barrier_5_5"]=="SL_AMBIGUOUS_SL_FIRST" for x in rows)}
        if strategy=="COSMOS":
            nn=[x for x in rows if x["cosmos_native"]!="NA"]; t=sum(x["cosmos_native"]=="TP" for x in nn); z=sum(x["cosmos_native"].startswith("SL") for x in nn)
            m["native_tp_before_sl_pct"]=round(t/(t+z)*100,2) if t+z else None
            m["native_tp_count"]=t; m["native_sl_count"]=z
        metrics.append(m)
    report={"component_weights":weights if "weights" in locals() else None,"period_jalali":"1404/01/01–1404/12/29","period_gregorian":[START,END],"variant":args.variant,"sessions":len(sessions),"price_series_symbols":len(series),"signals":len(sigs),"outcomes":len(outcomes),"method":{"entry":"next trading session open; if no traded open, exclude as non-executable","horizons":"10 and 30 subsequent traded sessions","common_barriers":"fixed +5% TP / -5% SL; same-day double touch counted SL-first","cosmos_native_barriers":"TP clamp(1.6*realized_vol20,5%,12%); SL clamp(realized_vol20,3.5%,7%)","adjustments":"price_adjustments ratios applied only through signal date for features and through exit date for realized returns","codal":"not used: historical publication timestamps/content are not available in this DB; COSMOS news neutral=50 and Hunter fundamental score omitted","universe":"historical daily-price-active names, filtered using current instruments market classification; COSMOS top 60 by shares*price; Hunter default mid-risk threshold 200bn IRR and top 35 ranked","caveats":"current instrument classification and share count may cause survivorship/look-ahead bias; daily OHLC cannot resolve intraday order; suspensions/queues/limit execution not modeled; overlapping signals are counted independently; final incomplete horizons omitted"},"metrics":metrics,"daily_counts":daily_counts}
    (out/"backtest_summary.json").write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding="utf-8")
    if sigs:
        with (out/"backtest_signals.csv").open("w",newline="",encoding="utf-8-sig") as f:
            w=csv.DictWriter(f,fieldnames=sorted({k for row in sigs for k in row}));w.writeheader()
            for s in sigs:w.writerow({k:(json.dumps(v,ensure_ascii=False) if isinstance(v,(dict,list)) else v) for k,v in s.items()})
    if outcomes:
        with (out/"backtest_outcomes.csv").open("w",newline="",encoding="utf-8-sig") as f:
            w=csv.DictWriter(f,fieldnames=sorted({k for row in outcomes for k in row}));w.writeheader()
            for o in outcomes:w.writerow({k:(json.dumps(v,ensure_ascii=False) if isinstance(v,(dict,list)) else v) for k,v in o.items()})
    with (out/"backtest_metrics.csv").open("w",newline="",encoding="utf-8-sig") as f:
        w=csv.DictWriter(f,fieldnames=list(metrics[0].keys()) if metrics else ["strategy","horizon_sessions","n"]);w.writeheader();w.writerows(metrics)
    print(json.dumps({"sessions":len(sessions),"symbols":len(series),"signals":len(sigs),"outcomes":len(outcomes),"metrics":metrics},ensure_ascii=False,indent=2))

def make_signal(strategy,day,x,tp_pct,sl_pct,vol20,extra=None):
    return {"strategy":strategy,"date":day,"code":x["code"],"symbol":x["symbol"],"score":round(x.get("score",0),4),"prob_raw":round(x.get("prob",0),4),"entry_reference":x["now"],"vol20":round(vol20 or 0,4),"gap_pct":round(x.get("gap",0),4),"vol_ratio":round(x.get("volratio",0),4),"discovery":bool(x.get("discovery",False)),**(extra or {})}

if __name__=="__main__": main()
