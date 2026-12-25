"""Run at repo root on a disposable Linux Docker host with free loopback ports.
Uses fresh data, temporary RSA keys and synthetic JWTs. Only stops its own processes.
"""

import os, subprocess as sp, tempfile, time, glob, secrets, json, base64, requests, pathlib
from cryptography.hazmat.primitives.asymmetric import rsa, padding
from cryptography.hazmat.primitives import hashes, serialization as s


def docker(*cmd):
    return sp.check_output(["docker", *cmd], text=True).strip()


def b64(b):
    return base64.urlsafe_b64encode(b).rstrip(b"=").decode()


def enc(x):
    return b64(json.dumps(x).encode())


key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
client = requests.Session()
client.trust_env = False


def token(uid):
    now = int(time.time())
    text = (
        enc(dict(alg="RS256", kid=kid, typ="JWT"))
        + "."
        + enc(dict(iss="sealed-auth", sub=str(uid), iat=now, exp=now + 900))
    )
    return (
        "Bearer "
        + text
        + "."
        + b64(key.sign(text.encode(), padding.PKCS1v15(), hashes.SHA256()))
    )


with tempfile.TemporaryDirectory() as wd:
    priv = pathlib.Path(wd) / "private.pem"
    pub = pathlib.Path(wd) / "public.pem"
    priv.write_bytes(
        key.private_bytes(s.Encoding.PEM, s.PrivateFormat.PKCS8, s.NoEncryption())
    )
    pub.write_bytes(
        key.public_key().public_bytes(
            s.Encoding.PEM, s.PublicFormat.SubjectPublicKeyInfo
        )
    )
    env = dict(
        os.environ,
        JWT_PRIVATE_KEY=priv.as_uri(),
        JWT_PUBLIC_KEY=pub.as_uri(),
        DB_USERNAME="postgres",
        DB_PASSWORD=secrets.token_hex(16),
    )
    env["POSTGRES_PASSWORD"] = env["DB_PASSWORD"]
    cid = sp.check_output(
        [
            "docker",
            "run",
            "--rm",
            "-d",
            "-p",
            "127.0.0.1:15432:5432",
            "-e",
            "POSTGRES_PASSWORD",
            "postgres:17-alpine",
        ],
        env=env,
        text=True,
    ).strip()
    procs = []
    try:
        for i in range(30):
            if not sp.call(
                [
                    "docker",
                    "exec",
                    cid,
                    "pg_isready",
                    "-h",
                    "127.0.0.1",
                    "-U",
                    "postgres",
                ],
                stdout=sp.DEVNULL,
            ):
                break
            time.sleep(1)
        for name in ["auth_db", "sealed_db", "notify_db"]:
            docker("exec", cid, "createdb", "-U", "postgres", name)

        def sql(db, q):
            return docker(
                "exec",
                cid,
                "psql",
                "-U",
                "postgres",
                "-d",
                db + "_db",
                "-At",
                "-v",
                "ON_ERROR_STOP=1",
                "-c",
                q,
            )

        broker = docker(
            "run",
            "--rm",
            "-d",
            "--user",
            "0:0",
            "-p",
            "127.0.0.1:19092:19092",
            "--tmpfs",
            "/var/lib/redpanda/data:rw,size=8g",
            "redpandadata/redpanda:v24.2.7",
            "redpanda",
            "start",
            "--mode",
            "dev-container",
            "--smp",
            "1",
            "--kafka-addr",
            "internal://0.0.0.0:9092,external://0.0.0.0:19092",
            "--advertise-kafka-addr",
            "internal://localhost:9092,external://127.0.0.1:19092",
        )
        redis = docker("run", "--rm", "-d", "-p", "127.0.0.1:6379:6379", "redis:8")
        ports = {
            "gateway": 18080,
            "auth-service": 18082,
            "sealed-service": 18081,
            "notification-service": 18083,
        }
        for name in ports:
            jar = next(
                x for x in glob.glob(name + "/build/libs/*.jar") if "plain" not in x
            )
            args = [
                "java",
                "-jar",
                jar,
                "--server.address=127.0.0.1",
                "--server.port=" + str(ports[name]),
                "--auth.jwks-uri=http://127.0.0.1:18082/.well-known/jwks.json",
                "--SEALED_URI=http://127.0.0.1:18081",
                "--NOTIFICATION_URI=http://127.0.0.1:18083",
            ]
            if name != "gateway":
                db = {
                    "auth-service": "auth_db",
                    "sealed-service": "sealed_db",
                    "notification-service": "notify_db",
                }[name]
                args.append(
                    "--spring.datasource.url=jdbc:postgresql://127.0.0.1:15432/" + db
                )
            procs.append(
                sp.Popen(
                    args,
                    env=env,
                    stdout=open(pathlib.Path(wd) / name, "w"),
                    stderr=sp.STDOUT,
                )
            )
        for port, path in [
            (18082, "/.well-known/jwks.json"),
            (18081, "/api/sealeds/sent"),
            (18083, "/api/notifications"),
            (18080, "/api/notifications"),
        ]:
            for i in range(120):
                assert all(p.poll() is None for p in procs), "startup error"
                try:
                    r = client.get("http://127.0.0.1:" + str(port) + path, timeout=3)
                    if port == 18082:
                        kid = r.json()["keys"][0]["kid"]
                    else:
                        assert r.status_code == 401, r.status_code
                    break
                except requests.ConnectionError:
                    time.sleep(1)
            else:
                raise Exception(port)
        print("four jars started, JWKS served, direct and gateway unauthenticated 401")
        url = "http://127.0.0.1:18080/api/sealeds"
        notify = "http://127.0.0.1:18080/api/notifications"
        a = {"Authorization": token(7)}
        b = {"Authorization": token(8)}

        def create(label):
            payload = dict(
                recipientId=8,
                title="private-title",
                content="private-body",
                revealAt="2099-01-01T00:00:00Z",
            )
            r = client.post(
                url, json=payload, headers={**a, "Idempotency-Key": label}, timeout=10
            )
            assert r.status_code == 201, r.status_code
            return r.json()["id"]

        root = pathlib.Path(wd)
        out = pathlib.Path(tempfile.mkdtemp(prefix="audit-", dir="."))
        print("output", out)
        import concurrent.futures as cf

        print("redis", docker("exec", redis, "redis-cli", "ping"))
        gid = create("probe")
        sql(
            "sealed",
            f"update sealed_gifts set created_at=now()-interval '2 days', reveal_at=now()-interval '1 day' where id={gid}",
        )
        for _ in range(40):
            rows = client.get(notify, headers=b).json()
            if rows:
                break
            time.sleep(1)
        read = notify + "/" + str(rows[0]["id"]) + "/read"
        print(
            "notification",
            rows[0]["giftId"] == gid,
            "foreign list",
            client.get(notify, headers=a).json(),
            "foreign patch",
            client.patch(read, headers=a).status_code,
        )
        with cf.ThreadPoolExecutor(2) as ex:
            print(
                "concurrent",
                list(
                    ex.map(
                        lambda _: requests.patch(read, headers=b).status_code, range(2)
                    )
                ),
            )

        def stamp():
            return sql("notify", "select read_at from notifications where id=1")

        st = stamp()
        print("repeat", client.patch(read, headers=b).status_code, st == stamp())
        sql(
            "notify",
            """insert into notifications(recipient_id,gift_id,notification_type,source_event_id)
        select 8,1000000+i,'SealedGiftRevealed',gen_random_uuid() from generate_series(1,20000) i; analyze notifications""",
        )

        def backlog():
            return sql(
                "sealed", "select pending,failed,max_attempts from outbox_backlog"
            )

        def load(vu, dur, first):
            start = time.monotonic()
            with open(out / f"vu{vu}.json", "w") as f:
                proc = sp.Popen(
                    [
                        "k6",
                        "run",
                        "--quiet",
                        "--no-usage-report",
                        "docs/m2-audit/load.js",
                    ],
                    env=dict(
                        os.environ,
                        SENDER=token(7),
                        RECIPIENT=token(8),
                        DURATION=dur,
                        VUS=str(vu),
                        RUN="vu" + str(vu),
                        FIRST=str(first),
                    ),
                    stdout=f,
                )
                with open(out / f"vu{vu}.csv", "w") as csv:
                    print(
                        "seconds,pending,failed,max_attempts,cgroup_cpu_usec,cgroup_throttled_usec,java_rss_kib",
                        file=csv,
                    )
                    while proc.poll() == None:
                        stat = dict(
                            v.split()
                            for v in pathlib.Path("/sys/fs/cgroup/cpu.stat")
                            .read_text()
                            .splitlines()
                        )
                        rss = sum(
                            int(sp.check_output(["ps", "-p", str(p.pid), "-o", "rss="]))
                            for p in procs
                        )
                        print(
                            round(time.monotonic() - start, 2),
                            backlog().replace("|", ","),
                            stat["usage_usec"],
                            stat["throttled_usec"],
                            rss,
                            file=csv,
                            sep=",",
                            flush=True,
                        )
                        time.sleep(2)
                print("load", vu, proc.returncode, backlog())
                assert proc.returncode == 0

        load(2, "10s", 2)
        load(4, "30s", 3002)
        load(12, "45s", 10002)
        print(
            "gifts",
            sql("sealed", "select count(*),count(canceled_at) from sealed_gifts"),
        )

        with open("docs/m2-audit/plans.sql") as plans, open(
            out / "plans.txt", "w"
        ) as target:
            sp.run(
                [
                    "docker",
                    "exec",
                    "-i",
                    cid,
                    "psql",
                    "-U",
                    "postgres",
                    "-d",
                    "sealed_db",
                    "-v",
                    "ON_ERROR_STOP=1",
                ],
                stdin=plans,
                stdout=target,
                check=True,
            )
        with open("docs/m2-p1/compare.sql") as query, open(out / "compare.txt", "w") as target:
            sp.run(["docker","exec","-i",cid,"psql","-U","postgres","-d","notify_db",
                    "-v","ON_ERROR_STOP=1"],stdin=query,stdout=target,check=True)
        with open(out / "poll.txt", "w") as target:
            sp.run(["python", "docs/m2-audit/poll.py", cid], stdout=target, check=True)
        print("drain", backlog())

        def waitdrain():
            for _ in range(300):
                if backlog() == "0|0|0":
                    return
                time.sleep(1)
            raise RuntimeError("not drained")

        waitdrain()
        print(
            "drained",
            sql(
                "sealed",
                "select count(*),count(distinct event_id),max(attempts) from outbox",
            ),
        )
        print(
            "reads",
            sql(
                "notify", "select count(*) from notifications where read_at is not null"
            ),
        )
        print(
            "broker",
            docker("exec", broker, "rpk", "topic", "describe", "sealed-events", "-p")[
                :700
            ],
        )
        print("baseline", backlog())
        print("settings",os.getenv("OUTBOX_RELAY_MAXINFLIGHT","default"),os.getenv("FIXED","no"))
        docker("kill", "--signal=STOP", broker)
        try:
            now = time.monotonic()
            probe = create("outage")
            eid = sql(
                "sealed", f"select event_id from outbox where aggregate_id='{probe}'"
            )

            def sample():
                print(
                    round(time.monotonic() - now, 2),
                    backlog(),
                    sql(
                        "sealed",
                        f"select count(*) from outbox where event_type='SealedGiftRevealed' and aggregate_id='{probe}'",
                    ),
                )

            time.sleep(2)
            sql(
                "sealed",
                f"update sealed_gifts set created_at=now()-interval '2 days',reveal_at=now()-interval '1 day' where id={probe}",
            )
            sample()
            for _ in range(10):
                print("idle_outbox_seconds",sql("sealed", """select coalesce(max(extract(epoch from clock_timestamp()-xact_start)),0)
                from pg_stat_activity where state='idle in transaction' and query ilike '%outbox%'"""))
                time.sleep(.9)
            sample()
            time.sleep(3)
            sample()
        finally:
            docker("kill", "--signal=CONT", broker)
        print("resumed")
        for _ in range(35):
            sample()
            if (
                sql(
                    "notify",
                    f"select count(*) from notifications where gift_id={probe}",
                )
                == "1"
                and backlog() == "0|0|0"
            ):
                break
            time.sleep(1)
        time.sleep(3)
        print(
            "after",
            sql(
                "sealed",
                f"select event_type,attempts,published_at is not null from outbox where aggregate_id='{probe}'",
            ),
            sql("notify", f"select count(*) from notifications where gift_id={probe}"),
        )
        print(
            "topic",
            docker("exec", broker, "rpk", "topic", "describe", "sealed-events", "-p")[
                :700
            ],
        )
        print("db", sql("sealed", "select count(*) from outbox"))
        from collections import Counter

        def reconcile():
            parts = docker(
                "exec", broker, "rpk", "topic", "describe", "sealed-events", "-p"
            ).splitlines()[1:]
            n = sum(int(row.split()[-1]) for row in parts)
            events = sp.check_output(
                [
                    "docker",
                    "exec",
                    broker,
                    "rpk",
                    "topic",
                    "consume",
                    "sealed-events",
                    "-o",
                    "start",
                    "-n",
                    str(n),
                    "-f",
                    "%v\\n",
                ],
                text=True,
                timeout=45,
            ).splitlines()
            ids = Counter(json.loads(x)["eventId"] for x in events)
            source = set(sql("sealed", "select event_id from outbox").splitlines())
            print(
                "db ids, records, unique, missing, extra, repeated, outage ID copies",
                len(source),
                len(events),
                len(ids),
                len(source - ids.keys()),
                len(ids.keys() - source),
                len(events) - len(ids),
                ids[eid],
            )
            print(
                "payload markers",
                sum(
                    any(
                        marker in x
                        for marker in (
                            "private-body",
                            "audit-body",
                            "private-title",
                            "audit-title",
                        )
                    )
                    for x in events
                ),
            )
            print(
                "end delay,p95,max seconds",
                sql(
                    "sealed",
                    f"""select max(published_at)-max(occurred_at),percentile_cont(.95) within group(order by extract(epoch from published_at-occurred_at)),max(extract(epoch from published_at-occurred_at)) from outbox where aggregate_id::bigint between 2 and {probe}-1""",
                ),
            )

        reconcile()

        def codes(t):
            return [
                client.get(u, headers={"Authorization": t}, timeout=8).status_code
                for u in [
                    notify,
                    "http://127.0.0.1:18083/api/notifications",
                    "http://127.0.0.1:18081/api/sealeds/sent",
                ]
            ]

        original = kid
        good = token(7)
        kid = "missing"
        unknown = token(7)
        kid = original
        print("valid", codes(good))
        print("missing kid", codes(unknown))
        print("warm", codes(good))
        procs[1].terminate()
        procs[1].wait(timeout=30)
        print("auth stopped cache", codes(good))
        print("auth stopped unknown", codes(unknown))
        print("auth stopped cache after miss", codes(good))
        for name in ports:
            raw = (root / name).read_text()
            print(
                name,
                "marker matches",
                sum(
                    raw.count(x)
                    for x in [
                        "private-title",
                        "private-body",
                        "audit-title",
                        "audit-body",
                        "Bearer eyJ",
                        env["DB_PASSWORD"],
                        "BEGIN PRIVATE KEY",
                    ]
                ),
                "errors",
                raw.count(" ERROR "),
            )
        giftrow = json.loads(
            sql(
                "sealed",
                f"select payload from outbox where aggregate_id='{probe}' and event_type='SealedGiftRevealed'",
            )
        )
        import uuid

        def emit(evt):
            sp.run(
                [
                    "docker",
                    "exec",
                    "-i",
                    broker,
                    "rpk",
                    "topic",
                    "produce",
                    "sealed-events",
                    "-k",
                    evt["key"],
                ],
                input=json.dumps(evt) + "\n",
                text=True,
                stdout=sp.DEVNULL,
                check=True,
            )

        def counts():
            print(
                "receipts, notifications, owner",
                sql(
                    "notify",
                    f"select (select count(*) from processed_event),count(*),min(recipient_id) from notifications where gift_id={probe}",
                ),
            )

        counts()
        emit(giftrow)
        giftrow["eventId"] = str(uuid.uuid4())
        emit(giftrow)
        time.sleep(2)
        counts()
        giftrow["payload"]["recipientId"] = 9
        emit(giftrow)
        time.sleep(2)
        counts()
        giftrow["eventId"] = str(uuid.uuid4())
        emit(giftrow)
        time.sleep(2)
        counts()
        print(
            "recipients",
            sql(
                "notify",
                f"select recipient_id from notifications where gift_id={probe} order by 1",
            ),
        )
        sql(
            "sealed",
            """insert into outbox(event_id,aggregate_id,event_type,topic,payload,occurred_at,status,next_attempt_at,aggregate_sequence)
        values(gen_random_uuid(),'0','probe','invalid topic','{}',now(),'PENDING',now(),1),(gen_random_uuid(),'0','probe','audit-good','{}',now(),'PENDING',now(),1)""",
        )
        for _ in range(4):
            time.sleep(2)
            print(
                "poison,good",
                sql(
                    "sealed",
                    "select topic,attempts,published_at is not null,last_error from outbox where event_type='probe' order by id",
                ),
            )
        sql(
            "sealed",
            f"""insert into outbox(event_id,aggregate_id,event_type,topic,payload,occurred_at,status,next_attempt_at,aggregate_sequence)
        select gen_random_uuid(),aggregate_id,'probe-copy','invalid topic',payload,now(),'PENDING',now(),2 from outbox where aggregate_id='{probe}' and event_type='SealedGiftRevealed'""",
        )
        time.sleep(3)
        lines = [
            line
            for line in (root / "sealed-service").read_text().splitlines()
            if "LoggingProducerListener" in line and "eventId" in line
        ]
        print(
            "producer log copies",
            len(lines),
            "fields",
            [
                field
                for field in [
                    "key=",
                    "eventId",
                    "recipientId",
                    "giftId",
                    "revealAt",
                    "private-title",
                    "private-body",
                    "audit-body",
                ]
                if any(field in line for line in lines)
            ],
        )
        print(
            "stall",
            sql(
                "sealed",
                f"select round(extract(epoch from occurred_at-reveal_at)::numeric-86400,3) from outbox o join sealed_gifts g on g.id::text=o.aggregate_id where g.id={probe} and event_type='SealedGiftRevealed'",
            ),
        )
    finally:
        for p in procs:
            p.terminate()
        for p in procs:
            p.wait(timeout=60)
        for c in [locals().get("redis"), locals().get("broker"), cid]:
            if c:
                sp.call(["docker", "stop", c])
