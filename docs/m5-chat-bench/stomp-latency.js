import ws from 'k6/ws';
import http from 'k6/http';
import exec from 'k6/execution';
import { sleep } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';

const stompPushLatencyMs = new Trend('stomp_push_latency_ms', true);
const restSendMs = new Trend('rest_send_ms', true);
const restSendErrors = new Rate('rest_send_errors');
const stompErrors = new Rate('stomp_errors');
const restSentCount = new Counter('rest_sent_count');
const stompReceivedCount = new Counter('stomp_received_count');
const stompConnectedCount = new Counter('stomp_connected_count');

const baseUrl = __ENV.BASE_URL || 'http://127.0.0.1:18080';
const wsUrl = __ENV.WS_URL || 'ws://127.0.0.1:18080/ws/chat';
const senderToken = __ENV.SENDER_TOKEN;
const recipientToken = __ENV.RECIPIENT_TOKEN;
const roomId = __ENV.ROOM_ID;
const runId = __ENV.RUN || 's4-stomp';
const subVus = Number(__ENV.SUB_VUS || 10);
const pubVus = Number(__ENV.PUB_VUS || 4);
const pubDurationSec = Number(__ENV.PUB_DURATION_SEC || 20);
const pubSleepSec = Number(__ENV.PUB_SLEEP_SEC || 0.05);

export const options = {
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max', 'count'],
  scenarios: {
    subscribers: {
      executor: 'per-vu-iterations',
      vus: subVus,
      iterations: 1,
      exec: 'runSubscriber',
      maxDuration: `${pubDurationSec + 10}s`,
    },
    publishers: {
      executor: 'constant-vus',
      vus: pubVus,
      duration: `${pubDurationSec}s`,
      startTime: '2s',
      exec: 'runPublisher',
    },
  },
};

export function runSubscriber() {
  const token = (__VU % 2 === 1) ? senderToken : recipientToken;
  const subId = `sub-${__VU}`;
  const destination = `/topic/chat/rooms/${roomId}`;

  const res = ws.connect(wsUrl, {}, function (socket) {
    let buffer = '';

    socket.on('open', function () {
      socket.send(
        `CONNECT\naccept-version:1.2\nhost:localhost\nAuthorization:Bearer ${token}\n\n\0`
      );
    });

    socket.on('message', function (data) {
      buffer += data;
      let nulIdx;
      while ((nulIdx = buffer.indexOf('\0')) >= 0) {
        const frame = buffer.slice(0, nulIdx);
        buffer = buffer.slice(nulIdx + 1);
        if (!frame.trim()) continue;

        if (frame.startsWith('CONNECTED')) {
          stompConnectedCount.add(1);
          socket.send(`SUBSCRIBE\nid:${subId}\ndestination:${destination}\n\n\0`);
        } else if (frame.startsWith('MESSAGE')) {
          const splitIdx = frame.indexOf('\n\n');
          const bodyStr = splitIdx >= 0 ? frame.slice(splitIdx + 2).trim() : '';
          try {
            const payload = JSON.parse(bodyStr);
            const parts = String(payload.content || '').split('|');
            const sentAt = Number(parts[0]);
            if (sentAt > 0) {
              const delta = Date.now() - sentAt;
              if (delta >= 0) {
                stompPushLatencyMs.add(delta);
                stompReceivedCount.add(1);
              }
            }
          } catch (_) {
            stompErrors.add(true);
          }
        } else if (frame.startsWith('ERROR')) {
          stompErrors.add(true);
        }
      }
    });

    socket.on('error', function () {
      stompErrors.add(true);
    });

    socket.setTimeout(function () {
      socket.send('DISCONNECT\n\n\0');
      socket.close();
    }, (pubDurationSec + 4) * 1000);
  });

  if (!res || res.status !== 101) {
    stompErrors.add(true);
  }
}

export function runPublisher() {
  const token = (__VU % 2 === 1) ? senderToken : recipientToken;
  const iter = exec.scenario.iterationInTest;
  const clientMsgId = `${runId}-vu${__VU}-it${iter}`;
  const sentAt = Date.now();

  const res = http.post(
    `${baseUrl}/api/chat/rooms/${roomId}/messages`,
    JSON.stringify({
      clientMsgId,
      content: `${sentAt}|${clientMsgId}`,
    }),
    {
      headers: {
        Authorization: `Bearer ${token}`,
        'Content-Type': 'application/json',
      },
      tags: { name: 'chat_stomp_pub' },
    }
  );

  restSendMs.add(res.timings.duration);
  const ok = res.status === 201 && res.json('seq') > 0;
  restSendErrors.add(!ok);
  if (ok) restSentCount.add(1);

  if (pubSleepSec > 0) sleep(pubSleepSec);
}

export function handleSummary(data) {
  const pickTrend = (name) => {
    const v = data.metrics[name] ? data.metrics[name].values : {};
    return { p50: v.med, p95: v['p(95)'], p99: v['p(99)'], max: v.max, count: v.count };
  };
  const pickCount = (name) => (data.metrics[name] ? data.metrics[name].values.count : 0);
  const pickRate = (name) => (data.metrics[name] ? data.metrics[name].values.rate : 0);

  const sent = pickCount('rest_sent_count');
  const received = pickCount('stomp_received_count');
  const expectedDeliveries = sent * subVus;

  const summary = {
    scenario: 'S4-stomp-push-latency',
    run: runId,
    roomId: Number(roomId),
    subVus,
    pubVus,
    pubDurationSec,
    stompConnected: pickCount('stomp_connected_count'),
    restSentCount: sent,
    stompReceivedCount: received,
    expectedDeliveries,
    deliveryRatio: expectedDeliveries > 0 ? received / expectedDeliveries : 0,
    errorRates: {
      restSend: pickRate('rest_send_errors'),
      stomp: pickRate('stomp_errors'),
    },
    restSendMs: pickTrend('rest_send_ms'),
    stompPushLatencyMs: pickTrend('stomp_push_latency_ms'),
  };

  const out = { stdout: JSON.stringify(summary, null, 2) + '\n' };
  if (__ENV.SUMMARY_OUT) {
    out[__ENV.SUMMARY_OUT] = JSON.stringify(summary, null, 2) + '\n';
  }
  return out;
}
