"""Generate the audit comparison from archived artifacts, without raw application logs."""
from pathlib import Path
import json
import re

here = Path(__file__).resolve().parent
profiles = [here.parent / "m2-audit", here / "timed", here / "fixed", here / "candidate"]
def run(p, v):
    return json.loads((p/f"vu{v}.json").read_text())

def summary(p):
    return (p/'summary.txt').read_text() if (p/'summary.txt').exists() else (p/'http.txt').read_text()+(p/'recovery.txt').read_text()

print("# Before / After\n")
print("각 셀은 순서대로 p95 ms / p99 ms / TPS / 상태 오류 %다. 기준은 ee47864, 이후는 같은 시간 16슬롯, 같은 건수 16슬롯, 같은 시간 4슬롯이다.")
for v in (2,4,12):
    runs = [run(p,v) for p in profiles]
    print(f"\n## {v} VU\n")
    print("| API | Before | After | 고정 건수 | 4슬롯 |\n|---|---:|---:|---:|---:|")
    for k,t in runs[0].items():
        if isinstance(t,dict):
            cells=[f"{a['p(95)']:.2f} / {a['p(99)']:.2f} / {a['tps']:.2f} / {100*a['errorRate']:.2f}" for a in (r[k] for r in runs)]
            print(f"| {k} | "+" | ".join(cells)+" |")
    for label,fn in [('시간 s',lambda r:r['seconds']),('요청 건',lambda r:sum(a['count'] for a in r.values() if isinstance(a,dict))),('HTTP TPS',lambda r:sum(a['tps'] for a in r.values() if isinstance(a,dict)))]:
        print('| '+label+' | '+' | '.join(f'{fn(r):.2f}' for r in runs)+' |')
    print('| 미발행 | '+' | '.join(re.search(fr'load {v} 0 (\d+)',summary(p))[1] for p in profiles)+' |')

print('\n## 발행·장애 및 쿼리\n')
print('| 지표 | Before | After | 고정 건수 | 4슬롯 |\n|---|---:|---:|---:|---:|')
for label,pattern in [('발행 p95 s',r'end delay,p95,max seconds [^|]+\|([\d.]+)'),('발행 최대 s',r'end delay,p95,max seconds [^|]+\|[\d.]+\|([\d.]+)'),('공개 기록 지연 s',r'stall ([\d.]+)')]:
    print('| '+label+' | '+' | '.join(f'{float(re.search(pattern,summary(p))[1]):.3f}' for p in profiles)+' |')
print('| idle in transaction 표본 최대 s | 약 6.83 | '+' | '.join(str(max(map(float,re.findall(r'idle_outbox_seconds ([\d.]+)',summary(p))))) for p in profiles[1:])+' |')
for i,k in enumerate(['공개 선점','알림 첫 페이지','커서','미확인','읽음']):
    print('| '+k+' ms | '+' | '.join(re.findall(r'Execution Time: ([\d.]+)',(p/'plans.txt').read_text())[i] for p in profiles)+' |')

print('\n## 추가 인덱스 비용 및 선점 후보 조회\n')
print('각 실행 내 별도 합성 테이블에서 측정한 전후 값이다. 시간은 ms, 크기는 byte 단위다.\n')
print('| 실험 | INSERT 10만 V1 → V2 | UPDATE 1천 V1 → V2 | 전체 인덱스 V1 → V2 | 선점 SELECT V5 → 신규 |\n|---|---:|---:|---:|---:|')
for p in profiles[1:]:
    plan=(p/'compare.txt').read_text()
    times=re.findall(r'Execution Time: ([\d.]+)',plan)
    sizes=re.findall(r'(?:baseline|candidate) +\| +(\d+)',plan)
    assert len(times)==6 and len(sizes)==2
    print('| '+p.name+' | '+' | '.join(' → '.join(data) for data in (times[:2],times[2:4],sizes,times[4:]))+' |')
print('\n## Redpanda 정지와 복구\n')
print('| 실험 | DB ID 수 | Kafka 레코드 | 고유 ID | 누락 | 추가 | 중복 | 장애 중 예약 ID 사본 |\n|---|---:|---:|---:|---:|---:|---:|---:|')
for p in profiles:
    n=re.search(r'outage ID copies ([0-9 ]+)',summary(p))[1].split()
    print('| '+p.name+' | '+' | '.join(n)+' |')
