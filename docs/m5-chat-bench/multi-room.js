import http from 'k6/http';
import exec from 'k6/execution';
import { Trend, Rate, Counter } from 'k6/metrics';

const sendMs = new Trend('send_ms', true);
const sendErrors = new Rate('send_errors');
const sendOk = new Counter('send_ok');

const baseUrl = __ENV.BASE_URL || 'http://127.0.0.1:18080';
const senderToken = __ENV.SENDER_TOKEN;
const recipientToken = __ENV.RECIPIENT_TOKEN;
const roomIds = (__ENV.ROOM_IDS || '').split(',').map((s) => s.trim()).filter(Boolean);
const runId = __ENV.RUN || 's2-multi';

export const options = {
  vus: Number(__ENV.VUS || 10),
  duration: __ENV.DURATION || '30s',
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max', 'count'],
};

export default function () {
  const token = (__VU % 2 === 1) ? senderToken : recipientToken;
  const iter = exec.scenario.iterationInTest;
  const roomId = roomIds[(iter + __VU) % roomIds.length];
  const clientMsgId = `${runId}-vu${__VU}-it${iter}`;

  const res = http.post(
    `${baseUrl}/api/chat/rooms/${roomId}/messages`,
    JSON.stringify({
      clientMsgId,
      content: `multi-${clientMsgId}`,
    }),
    {
      headers: {
        Authorization: `Bearer ${token}`,
        'Content-Type': 'application/json',
      },
      tags: { name: 'chat_send_multi' },
    }
  );

  sendMs.add(res.timings.duration);
  const ok = res.status === 201 && res.json('seq') > 0;
  sendErrors.add(!ok);
  if (ok) {
    sendOk.add(1);
  }
}

export function handleSummary(data) {
  const seconds = data.state.testRunDurationMs / 1000;
  const httpReqs = data.metrics.http_reqs ? data.metrics.http_reqs.values.count : 0;
  const okCount = data.metrics.send_ok ? data.metrics.send_ok.values.count : 0;
  const trend = data.metrics.send_ms ? data.metrics.send_ms.values : {};
  const errRate = data.metrics.send_errors ? data.metrics.send_errors.values.rate : 0;

  const summary = {
    scenario: 'S2-multi-room',
    run: runId,
    roomCount: roomIds.length,
    vus: options.vus,
    durationTarget: options.duration,
    seconds,
    httpReqs,
    okCount,
    tps: okCount / seconds,
    httpTps: httpReqs / seconds,
    errorRate: errRate,
    latencyMs: {
      p50: trend.med,
      p95: trend['p(95)'],
      p99: trend['p(99)'],
      max: trend.max,
    },
  };

  const out = { stdout: JSON.stringify(summary, null, 2) + '\n' };
  if (__ENV.SUMMARY_OUT) {
    out[__ENV.SUMMARY_OUT] = JSON.stringify(summary, null, 2) + '\n';
  }
  return out;
}
