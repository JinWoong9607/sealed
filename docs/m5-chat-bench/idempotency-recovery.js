import http from 'k6/http';
import exec from 'k6/execution';
import { Trend, Rate, Counter } from 'k6/metrics';

const sendFreshMs = new Trend('send_fresh_ms', true);
const sendDupMs = new Trend('send_dup_ms', true);
const recoverMs = new Trend('recover_ms', true);

const freshErrors = new Rate('fresh_errors');
const dupErrors = new Rate('dup_errors');
const recoverErrors = new Rate('recover_errors');

const freshOk = new Counter('fresh_ok');
const dupOk = new Counter('dup_ok');
const recoverOk = new Counter('recover_ok');

const baseUrl = __ENV.BASE_URL || 'http://127.0.0.1:18080';
const senderToken = __ENV.SENDER_TOKEN;
const recipientToken = __ENV.RECIPIENT_TOKEN;
const roomIds = (__ENV.ROOM_IDS || '').split(',').map((s) => s.trim()).filter(Boolean);
const dupRate = Number(__ENV.DUP_RATE || 0.2);
const recoverEvery = Number(__ENV.RECOVER_EVERY || 10);
const runId = __ENV.RUN || 's3-idemp';

export const options = {
  vus: Number(__ENV.VUS || 50),
  duration: __ENV.DURATION || '30s',
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max', 'count'],
};

// Per-VU history for deterministic idempotency replay and mid-stream afterSeq recovery.
let lastSent = null;
let localIter = 0;

export default function () {
  localIter += 1;
  const isSender = (__VU % 2 === 1);
  const token = isSender ? senderToken : recipientToken;
  const headers = {
    Authorization: `Bearer ${token}`,
    'Content-Type': 'application/json',
  };

  // 1) Duplicate clientMsgId replay (default 20%)
  if (lastSent && Math.random() < dupRate) {
    const res = http.post(
      `${baseUrl}/api/chat/rooms/${lastSent.roomId}/messages`,
      JSON.stringify({
        clientMsgId: lastSent.clientMsgId,
        content: lastSent.content,
      }),
      { headers, tags: { name: 'chat_send_dup' } }
    );
    sendDupMs.add(res.timings.duration);
    const ok = (res.status === 200 || res.status === 201)
      && res.json('seq') === lastSent.seq
      && res.json('id') === lastSent.id;
    dupErrors.add(!ok);
    if (ok) dupOk.add(1);
    return;
  }

  // 2) Fresh message write
  const iter = exec.scenario.iterationInTest;
  const roomId = roomIds[(iter + __VU) % roomIds.length];
  const clientMsgId = `${runId}-vu${__VU}-it${iter}`;
  const content = `s3-${clientMsgId}`;

  const res = http.post(
    `${baseUrl}/api/chat/rooms/${roomId}/messages`,
    JSON.stringify({ clientMsgId, content }),
    { headers, tags: { name: 'chat_send_fresh' } }
  );
  sendFreshMs.add(res.timings.duration);
  const ok = res.status === 201 && res.json('seq') > 0;
  freshErrors.add(!ok);
  if (!ok) return;

  const id = res.json('id');
  const seq = res.json('seq');
  freshOk.add(1);
  lastSent = { roomId, clientMsgId, content, id, seq };

  // 3) Periodic afterSeq catch-up query verifying strict ascending order & no skipped seq > afterSeq
  if (recoverEvery > 0 && localIter % recoverEvery === 0 && seq > 1) {
    const afterSeq = Math.max(0, seq - 25);
    const recRes = http.get(
      `${baseUrl}/api/chat/rooms/${roomId}/messages?afterSeq=${afterSeq}&limit=50`,
      {
        headers: { Authorization: `Bearer ${token}` },
        tags: { name: 'chat_recover_after_seq' },
      }
    );
    recoverMs.add(recRes.timings.duration);

    let recValid = recRes.status === 200;
    if (recValid) {
      const body = recRes.json();
      const msgs = body.messages || [];
      let prev = afterSeq;
      for (let i = 0; i < msgs.length; i++) {
        if (msgs[i].seq !== prev + 1) {
          recValid = false;
          break;
        }
        prev = msgs[i].seq;
      }
      if (msgs.length > 0 && body.nextCursor !== msgs[msgs.length - 1].seq) {
        recValid = false;
      }
    }
    recoverErrors.add(!recValid);
    if (recValid) recoverOk.add(1);
  }
}

export function handleSummary(data) {
  const seconds = data.state.testRunDurationMs / 1000;
  const pickTrend = (name) => {
    const v = data.metrics[name] ? data.metrics[name].values : {};
    return { p50: v.med, p95: v['p(95)'], p99: v['p(99)'], max: v.max };
  };
  const pickCount = (name) => (data.metrics[name] ? data.metrics[name].values.count : 0);
  const pickRate = (name) => (data.metrics[name] ? data.metrics[name].values.rate : 0);

  const freshCount = pickCount('fresh_ok');
  const dupCount = pickCount('dup_ok');
  const recoverCount = pickCount('recover_ok');
  const httpReqs = pickCount('http_reqs');

  const summary = {
    scenario: 'S3-idempotency-recovery',
    run: runId,
    roomCount: roomIds.length,
    dupRateTarget: dupRate,
    vus: options.vus,
    durationTarget: options.duration,
    seconds,
    httpReqs,
    httpTps: httpReqs / seconds,
    freshOk: freshCount,
    dupOk: dupCount,
    recoverOk: recoverCount,
    writeTps: (freshCount + dupCount) / seconds,
    errorRates: {
      fresh: pickRate('fresh_errors'),
      dup: pickRate('dup_errors'),
      recover: pickRate('recover_errors'),
    },
    latencyMs: {
      fresh: pickTrend('send_fresh_ms'),
      dup: pickTrend('send_dup_ms'),
      recover: pickTrend('recover_ms'),
    },
  };

  const out = { stdout: JSON.stringify(summary, null, 2) + '\n' };
  if (__ENV.SUMMARY_OUT) {
    out[__ENV.SUMMARY_OUT] = JSON.stringify(summary, null, 2) + '\n';
  }
  return out;
}
