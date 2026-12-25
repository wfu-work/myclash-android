#!/usr/bin/env python3
"""Extract successful benchmark windows from raw AndroidJUnitRunner output."""
import argparse
import csv
from pathlib import Path
import sys
from verify_device import verify_log
from release import require


def windows(path):
    log = path.read_text()
    verify_log(log, 1)
    complete = "stableIds=true" in log or "uiOnly sockets=200 stablePid=true" in log
    require(complete and "tun=false portsReleased=true" in log, "Missing cleanup or stability check")
    for line in log.splitlines():
        if "metric=" not in line:
            continue
        window, *values = line.split("metric=", 1)[1].split()
        if window not in ("home", "scroll", "background", "idleSleep", "sleep", "soak"):
            continue
        metrics = dict(field.split("=", 1) for field in values)
        cpu = (int(metrics["uiCpuMs"]) + int(metrics["bgCpuMs"])) * 100 / int(metrics["ms"])
        memory = (int(metrics["uiKb"]) + int(metrics["bgKb"])) / 1024
        frames = int(metrics["frames"])
        jank = int(metrics["jank"])
        if frames <= 0:
            metrics.update(p50Ms="", p95Ms="")
        yield dict(file=str(path.name), phase=window, cpuPct=round(cpu, 3), pssMiB=round(memory, 2),
                   jankPct=round(100 * jank / frames, 2) if frames > 0 and jank >= 0 else "", **metrics)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", type=Path, nargs="+")
    rows = [row for path in parser.parse_args().logs for row in windows(path)]
    require(rows, "No measured windows")
    writer = csv.DictWriter(sys.stdout, fieldnames=rows[0].keys())
    writer.writeheader()
    writer.writerows(rows)
