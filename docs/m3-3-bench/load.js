import http from 'k6/http';
import exec from 'k6/execution';
import { sleep } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';

const createMs = new Trend('create_ms', true);
const joinMs = new Trend('join_ms', true);
const pollMs = new Trend('poll_ms', true);
const payMs = new Trend('pay_ms', true);
const cancelMs = new Trend('cancel_ms', true);
const waitToAdmitMs = new Trend('wait_to_admit_ms', true);

const createErr = new Rate('create_errors');
const joinErr = new Rate('join_errors');
const pollErr = new Rate('poll_errors');
const payErr = new Rate('pay_errors');
const cancelErr = new Rate('cancel_errors');
const queueFullRate = new Rate('queue_full_rate');

const paidCount = new Counter('paid_completed');
const queueFullCount = new Counter('queue_full_count');
const unadmittedTimeoutCount = new Counter('unadmitted_timeout_count');
const pollTotalCount = new Counter('poll_total_count');
const cancelTotalCount = new Counter('cancel_total_count');

const maxPolls = Number(__ENV.MAX_POLLS || 250);
const pollIntervalSec = Number(__ENV.POLL_INTERVAL_SEC || 0.02);
const cancelEvery = Number(__ENV.CANCEL_EVERY || 10);

export const options = {
  vus: Number(__ENV.VUS || 10),
  duration: __ENV.DURATION || '30s',
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max', 'count'],
};

const baseUrl = __ENV.BASE_URL || 'http://127.0.0.1:18080/api/sealeds';
const authHeader = __ENV.SENDER;
const runId = __ENV.RUN || 'm33';

export default function () {
  const iter = exec.scenario.iterationInTest;
  const baseHeaders = { Authorization: authHeader };

  // 1. Create gift
  const createRes = http.post(
    baseUrl,
    JSON.stringify({
      recipientId: 8,
      title: 'm33-load-title',
      content: 'm33-load-body',
      revealAt: '2099-01-01T00:00:00Z',
    }),
    {
      headers: {
        ...baseHeaders,
        'Content-Type': 'application/json',
        'Idempotency-Key': `${runId}-gift-${iter}`,
      },
      tags: { name: 'create' },
    }
  );
  createMs.add(createRes.timings.duration);
  const createdOk = createRes.status === 201;
  createErr.add(!createdOk);
  if (!createdOk) return;

  const giftId = createRes.json('id');
  const queueUrl = `${baseUrl}/${giftId}/payment-queue`;
  const payUrl = `${baseUrl}/${giftId}/payments`;

  // 2. Join payment queue
  const waitStart = Date.now();
  const joinRes = http.post(queueUrl, null, {
    headers: baseHeaders,
    tags: { name: 'queue_join' },
  });
  joinMs.add(joinRes.timings.duration);

  if (joinRes.status === 429) {
    queueFullRate.add(true);
    queueFullCount.add(1);
    joinErr.add(false);
    sleep(0.05);
    return;
  }

  queueFullRate.add(false);
  if (joinRes.status !== 200) {
    joinErr.add(true);
    return;
  }
  joinErr.add(false);

  let status = joinRes.json('status');
  let token = joinRes.json('token');

  // 3. Poll until ADMITTED (if WAITING)
  let polls = 0;
  while (status === 'WAITING' && polls < maxPolls) {
    sleep(pollIntervalSec);
    polls += 1;
    pollTotalCount.add(1);
    const pollRes = http.get(queueUrl, {
      headers: baseHeaders,
      tags: { name: 'queue_poll' },
    });
    pollMs.add(pollRes.timings.duration);
    if (pollRes.status !== 200) {
      pollErr.add(true);
      return;
    }
    pollErr.add(false);
    status = pollRes.json('status');
    token = pollRes.json('token');
  }

  if (status !== 'ADMITTED' || !token) {
    unadmittedTimeoutCount.add(1);
    http.del(queueUrl, null, {
      headers: baseHeaders,
      tags: { name: 'queue_leave' },
    });
    return;
  }

  waitToAdmitMs.add(Date.now() - waitStart);

  // 4. Pay with Admission-Token
  const payRes = http.post(payUrl, JSON.stringify({ amount: 700 }), {
    headers: {
      ...baseHeaders,
      'Content-Type': 'application/json',
      'Admission-Token': token,
      'Idempotency-Key': `${runId}-pay-${iter}`,
    },
    tags: { name: 'pay' },
  });
  payMs.add(payRes.timings.duration);
  const paidOk = payRes.status === 200 && payRes.json('status') === 'PAID';
  payErr.add(!paidOk);
  if (!paidOk) return;
  paidCount.add(1);

  // 5. Cancel a fixed share of paid gifts to exercise REFUND_PENDING -> REFUNDED
  if (cancelEvery > 0 && iter % cancelEvery === 0) {
    const cancelRes = http.post(`${baseUrl}/${giftId}/cancel`, null, {
      headers: baseHeaders,
      tags: { name: 'cancel' },
    });
    cancelMs.add(cancelRes.timings.duration);
    const cancelOk = cancelRes.status === 204;
    cancelErr.add(!cancelOk);
    if (cancelOk) cancelTotalCount.add(1);
  }
}

export function handleSummary(data) {
  const seconds = data.state.testRunDurationMs / 1000;
  const pickTrend = (name) => {
    const m = data.metrics[name];
    return m ? m.values : null;
  };
  const pickRate = (name) => {
    const m = data.metrics[name];
    return m ? m.values.rate : 0;
  };
  const pickCount = (name) => {
    const m = data.metrics[name];
    return m ? m.values.count : 0;
  };

  const httpReqs = pickCount('http_reqs');
  const summary = {
    run: runId,
    vus: options.vus,
    durationTarget: options.duration,
    seconds,
    httpReqs,
    httpTps: httpReqs / seconds,
    paidCompleted: pickCount('paid_completed'),
    paidTps: pickCount('paid_completed') / seconds,
    queueFullCount: pickCount('queue_full_count'),
    queueFullRate: pickRate('queue_full_rate'),
    unadmittedTimeoutCount: pickCount('unadmitted_timeout_count'),
    pollTotalCount: pickCount('poll_total_count'),
    cancelTotalCount: pickCount('cancel_total_count'),
    latency: {
      create: pickTrend('create_ms'),
      queue_join: pickTrend('join_ms'),
      queue_poll: pickTrend('poll_ms'),
      pay: pickTrend('pay_ms'),
      cancel: pickTrend('cancel_ms'),
      wait_to_admit: pickTrend('wait_to_admit_ms'),
    },
    errorRates: {
      create: pickRate('create_errors'),
      queue_join: pickRate('join_errors'),
      queue_poll: pickRate('poll_errors'),
      pay: pickRate('pay_errors'),
      cancel: pickRate('cancel_errors'),
    },
  };

  const outputs = {
    stdout: JSON.stringify(summary, null, 2) + '\n',
  };
  if (__ENV.SUMMARY_OUT) {
    outputs[__ENV.SUMMARY_OUT] = JSON.stringify(summary, null, 2) + '\n';
  }
  return outputs;
}
