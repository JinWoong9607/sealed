"""Run after plans.sql with the isolated postgres container ID as argv[1]."""

from concurrent.futures import ThreadPoolExecutor
import subprocess as sp
import sys
import time


def sql(query):
    return sp.check_output(
        [
            "docker",
            "exec",
            sys.argv[1],
            "psql",
            "-qAt",
            "-U",
            "postgres",
            "-d",
            "sealed_db",
            "-v",
            "ON_ERROR_STOP=1",
            "-c",
            query,
        ],
        text=True,
    ).strip()


select = """SELECT id,recipient_id,reveal_at FROM audit.sealed_gifts
 WHERE canceled_at IS NULL AND reveal_event_recorded_at IS NULL AND reveal_at<=statement_timestamp()
 ORDER BY reveal_at,id LIMIT 100 FOR UPDATE SKIP LOCKED"""


def claim(i):
    return set(
        sql(
            f"BEGIN; SET application_name='poll{i}'; SET LOCAL lock_timeout='200ms'; "
            f"SELECT id FROM ({select}) s; SELECT pg_sleep(4); COMMIT"
        ).splitlines()
    )


with ThreadPoolExecutor(8) as pool:
    tasks = [pool.submit(claim, i) for i in range(8)]
    for _ in range(20):
        count = sql(
            "SELECT count(*) FROM pg_stat_activity WHERE application_name LIKE 'poll%' AND wait_event='PgSleep'"
        )
        if count == "8":
            break
        time.sleep(0.05)
    print("overlapping holders", count)
    print(sql("EXPLAIN (ANALYZE,BUFFERS) " + select))
    sets = [t.result() for t in tasks]
    print("claim sizes", [len(s) for s in sets], "unique", len(set.union(*sets)))
    assert count == "8" and len(set.union(*sets)) == 800
