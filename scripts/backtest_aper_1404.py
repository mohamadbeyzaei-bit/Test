#!/usr/bin/env python3
"""Causal historical backtest of the Sarmayehyar Aper rule on TSETMC SQLite."""
import argparse, csv, json, sqlite3
from collections import defaultdict
from bisect import bisect_right
from pathlib import Path
from statistics import mean

START, END = "2025-03-21", "2026-03-20"
DATA_END = "2026-06-30"
def avg(xs): return sum(xs)/len(xs) if xs else 0.0
def pct(a,b): return (a/b-1)*100 if b else 0.0

def load_db(path):
    con=sqlite3.connect(f"file:{Path(path).resolve()}?mode=ro",uri=True)
    con.row_factory=sqlite3.Row
    inst={str(r["ins_code"]):dict(symbol=r["symbol"],market=r["market"],shares=float(r["total_shares"] or 0))
          for r in con.execute("SELECT ins_code,symbol,market,total_shares FROM instruments")}
    events=defaultdict(list)
    for r in con.execute("SELECT ins_code,date,adjusted_close,unadjusted_close FROM price_adjustments WHERE date<=? ORDER BY ins_code,date",(DATA_END,)):
        u=float(r["unadjusted_close"] or 0); a=float(r["adjusted_close"] or 0)
        if u>0 and a>0: events[str(r["ins_code"])].append((r["date"],a/u))
    pref={}
    for code,ev in events.items():
        ds=[]; ps=[0.0]
        for d,ratio in ev: ds.append(d); ps.append(ps[-1]+__import__("math").log(ratio))
        pref[code]=(ds,ps)
    prices=defaultdict(list)
    q=con.execute("""SELECT ins_code,date,open,high,low,close,volume,value
                     FROM daily_prices WHERE date BETWEEN '2024-01-01' AND ? ORDER BY ins_code,date""",(DATA_END,))
    for r in q:
        code=str(r["ins_code"]); meta=inst.get(code)
        if not meta: continue
        market=(meta["market"] or "").lower()
        if any(t in market for t in ("مشتقه","اختیار","آتی","derivative","option")): continue
        prices[code].append((r["date"],float(r["open"] or 0),float(r["high"] or 0),
                             float(r["low"] or 0),float(r["close"] or 0),int(r["volume"] or 0),int(r["value"] or 0)))
    clients={}
    for r in con.execute("""SELECT ins_code,date,buy_n_volume,sell_n_volume
                            FROM client_types WHERE date BETWEEN ? AND ?""",(START,DATA_END)):
        clients[(str(r["ins_code"]),r["date"])]=(int(r["buy_n_volume"] or 0),int(r["sell_n_volume"] or 0))
    con.close()
    # Put every OHLC price on one common adjustment basis (through DATA_END).
    adj={}
    for code,rows in prices.items():
        ds,ps=pref.get(code,([], [0.0]))
        end=bisect_right(ds,DATA_END); out=[]
        for d,o,h,l,c,v,val in rows:
            k=bisect_right(ds,d); f=__import__("math").exp(ps[end]-ps[k])
            out.append((d,o*f,h*f,l*f,c*f,v,val))
        adj[code]=out
    return inst,adj,clients

def calc_canslim(code, rows, j, clients):
    # Exact available historical parts from the app's CAN SLIM routine:
    # N: close >= 90% of max close in 250 sessions; S: 5d avg volume >= 1.4x 50d;
    # I: institutional net buying. C/A depend on historical Codal publication data;
    # L/M require a dated index series, neither is present in this SQLite snapshot.
    closes=[r[4] for r in rows[max(0,j-249):j+1]]
    vols=[r[5] for r in rows[max(0,j-49):j+1]]
    n_ok=len(closes)>=100 and closes[-1]>=0.9*max(closes)
    s_ok=len(vols)>=50 and avg(vols[-5:])>=1.4*avg(vols)
    ct=clients.get((code,rows[j][0]))
    i_ok=(ct[0]>ct[1]) if ct else None
    vals=[n_ok,s_ok,i_ok]
    known=[v for v in vals if v is not None]
    ratio=sum(v is True for v in known)/len(known) if known else None
    return {"N":n_ok,"S":s_ok,"I":i_ok,"known":len(known),"pass_ratio":ratio}

def build_peaks(rows):
    # Precompute the app's +/-10-session local highs once per symbol.
    return [(rows[i][2],i) for i in range(10,len(rows)-10)
            if rows[i][2]>0 and all(rows[k][2]<=rows[i][2] for k in range(i-10,i+11))]

def find_peak(rows,j,peak_list,lookback=500):
    # Only use peaks already confirmed by 10 subsequent sessions (causal).
    lo=max(10,j-lookback); hi=j-10
    indices=[x[1] for x in peak_list]
    a=bisect_right(indices,lo-1)
    b=bisect_right(indices,hi)
    now=rows[j][4]
    near=[(ph,i) for ph,i in peak_list[a:b] if ph>=now and now>=ph*0.93]
    if not near: return None
    ph,i=min(near,key=lambda z:z[0])
    return ph,i,(1-now/ph)*100

def simulate(rows, signal_j, peak, horizon=10):
    trigger=peak*1.01; stop=peak*0.97
    # Allow up to 10 sessions after the signal for the breakout entry.
    entry_window=rows[signal_j+1:signal_j+1+horizon]
    entry_j=None; entry=None
    for k,r in enumerate(entry_window):
        d,o,h,l,c,v,val=r
        if h>=trigger:
            entry_j=signal_j+1+k
            entry=o if o>=trigger else trigger
            break
    if entry_j is None:
        return {"status":"NO_ENTRY","entry_date":"","entry_price":None,"exit_date":"","exit_price":None,"return_pct":None,"holding_sessions":0,"hit_date":""}
    target=entry*1.20
    # Holding period starts on the actual entry session, not the signal session.
    after=rows[entry_j:entry_j+horizon]
    for k,r in enumerate(after):
        d,o,h,l,c,v,val=r
        # If both barriers are touched in one daily candle, conservatively assume stop first.
        if l<=stop and h>=target:
            fill=o if o<stop else stop
            return {"status":"SL_AMBIGUOUS_SL_FIRST","entry_date":rows[entry_j][0],"entry_price":entry,
                    "exit_date":d,"exit_price":fill,"return_pct":pct(fill,entry),"holding_sessions":k+1,"hit_date":d}
        if l<=stop:
            fill=o if o<stop else stop
            return {"status":"SL","entry_date":future[entry_i][0],"entry_price":entry,
                    "exit_date":d,"exit_price":fill,"return_pct":pct(fill,entry),"holding_sessions":k+1,"hit_date":d}
        if h>=target:
            fill=o if o>target else target
            return {"status":"TP","entry_date":future[entry_i][0],"entry_price":entry,
                    "exit_date":d,"exit_price":fill,"return_pct":pct(fill,entry),"holding_sessions":k+1,"hit_date":d}
    if len(after)<horizon:
        return {"status":"CENSORED","entry_date":future[entry_i][0],"entry_price":entry,"exit_date":"","exit_price":None,"return_pct":None,"holding_sessions":len(after),"hit_date":""}
    last=after[-1]
    return {"status":"TIMEOUT","entry_date":future[entry_i][0],"entry_price":entry,"exit_date":last[0],
            "exit_price":last[4],"return_pct":pct(last[4],entry),"holding_sessions":len(after),"hit_date":""}

def summarize(rows, label):
    attempted=[r for r in rows if r["bucket"]==label]
    trades=[r for r in attempted if r["status"]!="NO_ENTRY"]
    done=[r for r in trades if r["return_pct"] is not None]
    tp=sum(r["status"]=="TP" for r in trades)
    sl=sum(r["status"].startswith("SL") for r in trades)
    timeout=sum(r["status"]=="TIMEOUT" for r in trades)
    return {"group":label,"signals":len(attempted),"entries":len(trades),"no_entry":len(attempted)-len(trades),
            "tp_20pct":tp,"sl_approx_3.96pct":sl,"timeout":timeout,
            "censored":sum(r["status"]=="CENSORED" for r in trades),
            "tp_share_of_decided_pct":round(tp/(tp+sl)*100,2) if tp+sl else None,
            "positive_return_pct":round(sum(r["return_pct"]>0 for r in done)/len(done)*100,2) if done else None,
            "mean_return_pct":round(avg([r["return_pct"] for r in done]),3) if done else None,
            "median_return_pct":round(sorted(r["return_pct"] for r in done)[len(done)//2],3) if done else None}

def main():
    ap=argparse.ArgumentParser()
    ap.add_argument("--db",required=True); ap.add_argument("--out",default="reports")
    args=ap.parse_args(); out=Path(args.out); out.mkdir(parents=True,exist_ok=True)
    inst,series,clients=load_db(args.db)
    signals=[]; outcomes=[]
    for code,rows in series.items():
        if len(rows)<270: continue
        peak_list=build_peaks(rows)
        # Date-to-row index; signals only during 1404.
        for j,r in enumerate(rows):
            day=r[0]
            if not (START<=day<=END) or r[5]<=0 or r[4]<=0: continue
            peak=find_peak(rows,j,peak_list,500)
            if not peak: continue
            ph,pi,gap=peak
            cs=calc_canslim(code,rows,j,clients)
            signal={"strategy":"APER","date":day,"code":code,"symbol":inst[code]["symbol"],
                    "peak":ph,"peak_date":rows[pi][0],"gap_to_peak_pct":round(gap,4),
                    "trigger_entry":ph*1.01,"stop_price":ph*.97,"target_pct":20,
                    "canslim_N":cs["N"],"canslim_S":cs["S"],"canslim_I":cs["I"],
                    "canslim_known":cs["known"],"canslim_pass_ratio":cs["pass_ratio"]}
            # Broad group: every near-peak Aper candidate. Filtered group: all 3
            # historical components known and at least 2 of 3 positive.
            broad={**signal,"bucket":"APER_ALL"}
            filtered=(cs["known"]==3 and cs["pass_ratio"]>=2/3)
            for bucket,keep in (("APER_ALL",True),("APER_CANSLIM_2OF3",filtered)):
                if not keep: continue
                sim=simulate(rows,j,ph,10)
                outcomes.append({**signal,"bucket":bucket,**sim})
            signals.append(signal)
    metrics=[summarize(outcomes,"APER_ALL"),summarize(outcomes,"APER_CANSLIM_2OF3")]
    report={"period_jalali":"1404/01/01–1404/12/29","period_gregorian":[START,END],
            "rule":{"candidate":"app-style local peak: high is max in +/-10 sessions; peak only becomes eligible after 10 following sessions; current close within 0-7% below the peak; 500-session lookback",
                    "entry":"first of next 10 sessions whose high reaches 1.01*peak; fill at open if it gaps above trigger, otherwise at trigger",
                    "stop":"0.97*peak (about -3.96% from trigger entry); gap-through stop filled at open",
                    "target":"20% above actual entry fill","holding":"10 traded sessions after entry",
                    "same_day":"daily OHLC cannot identify intraday order; if stop and target both touched, stop-first; entry-day stop touch is also conservatively treated as stop",
                    "canslim":"uses the app's historical N/S/I tests only. C/A need dated historical Codal statements; L/M need a dated index series, absent from the supplied SQLite snapshot. Filter means all N/S/I known and at least 2/3 pass; this is an explicit test proxy, not the full CAN SLIM score."},
            "data":{"price_symbols":len(series),"signals":len(signals),"outcomes":len(outcomes)},
            "metrics":metrics,
            "caveats":["Historical daily OHLC cannot resolve intraday sequencing, queues, price limits, slippage or fees.",
                       "Overlapping signals in the same symbol are counted independently.",
                       "Current instrument classification is a snapshot and may create survivorship bias.",
                       "No dated Codal history or dated official market-index series is available; full CAN SLIM cannot be reconstructed."]}
    (out/"aper_backtest_summary.json").write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding="utf-8")
    for name,data in (("aper_backtest_signals.csv",signals),("aper_backtest_outcomes.csv",outcomes),("aper_backtest_metrics.csv",metrics)):
        if not data: continue
        with (out/name).open("w",newline="",encoding="utf-8-sig") as f:
            w=csv.DictWriter(f,fieldnames=sorted({k for x in data for k in x}));w.writeheader();w.writerows(data)
    print(json.dumps({"signals":len(signals),"outcomes":len(outcomes),"metrics":metrics},ensure_ascii=False,indent=2))

if __name__=="__main__": main()
