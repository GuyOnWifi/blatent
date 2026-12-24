#!/usr/bin/env python3
"""Print open TCP ports in Android's wireless-debugging range, one per line.

Wireless debugging picks a new port each time it is switched on, and mDNS does
not cross a VPN. Checks many ports at once instead of one after another.
Usage: scan_ports.py HOST [FIRST LAST]
"""
import asyncio
import resource
import sys

TIMEOUT = 1.0


async def scan(host, first, last, width):
    gate = asyncio.Semaphore(width)

    async def probe(port):
        async with gate:
            try:
                _, writer = await asyncio.wait_for(asyncio.open_connection(host, port), TIMEOUT)
            except (OSError, asyncio.TimeoutError):
                return None
            writer.close()
            return port

    found = await asyncio.gather(*(probe(p) for p in range(first, last + 1)))
    return [p for p in found if p]


def main():
    host = sys.argv[1]
    first, last = (int(a) for a in sys.argv[2:4]) if len(sys.argv) > 3 else (30000, 49999)
    soft, hard = resource.getrlimit(resource.RLIMIT_NOFILE)
    want = 2048 if hard == resource.RLIM_INFINITY else min(2048, hard)
    if soft < want:
        resource.setrlimit(resource.RLIMIT_NOFILE, (want, hard))
        soft = want
    for port in asyncio.run(scan(host, first, last, max(32, min(1000, soft - 64)))):
        print(port)


main()
