#!/usr/bin/env python3
"""DriveLink Bridge DLB1 receiver. Only loopback TCP. No media files are written."""
import argparse
import array
import asyncio
import collections
import contextlib
import json
import math
import os
import re
import shutil
import socket
import statistics
import struct
import sys
import time

HOST = '127.0.0.1'
HEADER = struct.Struct('!4sBBHIQI')
AUDIO = struct.Struct('!IHH')
TOUCH = struct.Struct('!iii')
LIMIT = 4 << 20
START = re.compile(rb'\x00\x00(?:\x00)?\x01')
clock = time.monotonic


def emit(**report):
    print(json.dumps(report, ensure_ascii=False, separators=(',', ':')), flush=True)


def encode(typ, payload=b'', flags=0, sid=0, seq=0, ts=0):
    if len(payload) > LIMIT:
        raise ValueError('packet too large')
    return HEADER.pack(b'DLB1', typ, flags, sid, seq, ts, len(payload)) + payload


async def packet(reader):
    # A viewer may connect in the middle of an AOA stream. Preserve the next header
    # even if the magic straddles a TCP boundary or the partial AU exceeds 64 KiB.
    dropped = 0
    while True:
        try:
            magic = await reader.readuntil(b'DLB1')
        except asyncio.LimitOverrunError as e:
            if e.consumed <= 0:
                raise ValueError('invalid input buffer') from e
            await reader.readexactly(e.consumed)
            dropped += e.consumed
            if dropped > 2 * LIMIT:
                raise ValueError('no DLB1 header in 8 MiB')
            continue
        dropped += len(magic) - 4
        _, typ, flags, sid, seq, ts, size = HEADER.unpack(b'DLB1' + await reader.readexactly(20))
        if size > LIMIT or typ not in range(1, 9):
            if not dropped:
                raise ValueError('invalid packet type or size')
            dropped += 24
            continue
        if dropped:
            emit(state='resynced', discarded_bytes=dropped)
        return typ, flags, sid, seq, ts, await reader.readexactly(size)


def ms(n):
    return round(n * 1000, 2)


def sample_stats(q):
    if not q:
        return None
    a = sorted(q)
    return {'n': len(a), 'p50': ms(statistics.median(a)), 'p95': ms(a[math.ceil(len(a)*.95)-1])}


def annex(data):
    if not data:
        return b'', 'empty'
    if data.startswith((b'\x00\x00\x00\x01', b'\x00\x00\x01')):
        return data, 'annexb'
    pos = 0
    seq = []
    while pos + 4 <= len(data) and len(seq) < 512:
        size = int.from_bytes(data[pos:pos+4], 'big')
        if not (1 <= size <= len(data) - pos - 4):
            break
        seq.append(data[pos+4:pos+4+size])
        pos += size + 4
    if pos == len(data):
        return b''.join(b'\x00\x00\x00\x01' + x for x in seq), 'avcc'
    if data[0] & 0x80 == 0 and 0 < data[0] & 31 < 24:
        return b'\x00\x00\x00\x01' + data, 'nal'
    return data, 'unknown'


class Probe:
    """Decode a copy into FFmpeg's null muxer. The media and stderr stay in memory."""
    def __init__(self, fmt):
        self.fmt = fmt
        self.proc = self.task = None
        self.frames = self.errors = self.skipped = self.samples = 0
        self.dim = None

    async def feed(self, data):
        if self.proc is None:
            extra = ['-flags', '+low_delay'] if self.fmt == 'h264' else []
            filter_args = ['-vf', 'showinfo=checksum=0', '-fps_mode', 'passthrough'] if self.fmt == 'h264' else ['-af', 'ashowinfo']
            self.proc = await asyncio.create_subprocess_exec(
                'ffmpeg', '-hide_banner', '-nostdin', '-nostats', '-loglevel', 'info',
                '-threads', '1', '-probesize', '32', '-analyzeduration', '1', *extra,
                '-f', self.fmt, '-i', 'pipe:0', *filter_args, '-f', 'null', '-',
                stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.DEVNULL,
                stderr=asyncio.subprocess.PIPE)
            self.task = asyncio.create_task(self._read())
        inp = self.proc.stdin
        if self.proc.returncode is not None or inp.is_closing() or inp.transport.get_write_buffer_size() > LIMIT:
            self.skipped += 1
            return
        try:
            inp.write(data)
        except (BrokenPipeError, ConnectionError):
            self.skipped += 1

    async def _read(self):
        while True:
            raw = await self.proc.stderr.readline()
            if not raw:
                break
            if b'showinfo' in raw and b' n:' in raw:
                self.frames += 1
                m = re.search(rb'\bs:(\d+)x(\d+)', raw)
                if m:
                    self.dim = m.group(1).decode() + 'x' + m.group(2).decode()
                m = re.search(rb'nb_samples:(\d+)', raw)
                if m:
                    self.samples += int(m.group(1))
            elif re.search(rb'(error|invalid|corrupt|missing|failed)', raw, re.I):
                self.errors += 1

    async def close(self):
        if not self.proc:
            return
        self.proc.stdin.close()
        try:
            await asyncio.wait_for(self.proc.wait(), 3)
        except asyncio.TimeoutError:
            self.proc.kill()
            await self.proc.wait()
        await self.task

    def info(self):
        return {'decoded': self.frames, 'dimensions': self.dim, 'samples': self.samples,
                'decode_warnings': self.errors, 'probe_skipped': self.skipped}


class AudioStats:
    def __init__(self):
        self.count = self.total = self.invalid = self.nonzero = self.peak = 0
        self.rates = collections.Counter()
        self.probe = None

    async def update(self, flags, data, verify):
        self.count += 1
        if len(data) <= AUDIO.size:
            self.invalid += 1
            return
        rate, channels, _ = AUDIO.unpack_from(data)
        raw = data[AUDIO.size:]
        self.total += len(raw)
        if not (8000 <= rate <= 192000 and channels in (1, 2)):
            self.invalid += 1
            return
        if flags == 0:
            self.rates[f'pcm16le/{rate}/{channels}'] += 1
            if len(raw) % (channels * 2):
                self.invalid += 1
                return
            samples = array.array('h', raw)
            if sys.byteorder != 'little':
                samples.byteswap()
            amp = max(abs(min(samples)), abs(max(samples)))
            self.peak = max(self.peak, amp)
            self.nonzero += int(amp > 0)
        elif flags == 1:
            self.rates[f'adts/{rate}/{channels}'] += 1
            if len(raw) < 7 or raw[0] != 255 or raw[1] & 0xf6 != 0xf0:
                self.invalid += 1
                return
            if verify:
                self.probe = self.probe or Probe('aac')
                await self.probe.feed(raw)
        else:
            self.invalid += 1

    def info(self):
        return dict(packets=self.count, bytes=self.total, formats=dict(self.rates),
                    invalid=self.invalid, pcm_peak=self.peak, nonzero_pcm_packets=self.nonzero,
                    aac=self.probe.info() if self.probe else None)


class Session:
    def __init__(self, writer, verify, ui=None):
        self.writer, self.verify, self.ui = writer, verify, ui
        self.start = self.last_report = clock()
        self.types, self.nals, self.packaging = (collections.Counter() for _ in range(3))
        self.audio = {}
        self.received = self.last_bytes = self.touches = self.seq = 0
        self.vbytes = self.last_video = self.last_decode = 0
        self.vtime = self.first_video = self.first_idr = None
        self.probe = Probe('h264') if verify else None
        self.rtt = collections.deque(maxlen=120)
        self.gaps = collections.deque(maxlen=600)
        self.pings = {}
        self.meta = set()
        self.alive = True

    def send(self, typ, body, sid=0):
        if not self.alive or self.writer.is_closing():
            return
        self.seq = (self.seq + 1) & 0xffffffff
        self.writer.write(encode(typ, body, sid=sid, seq=self.seq, ts=time.monotonic_ns()//1000))

    def request_key(self):
        self.send(8, b"")

    def touch(self, action, x, y):
        if action not in (0, 1, 2, 3) or not (0 <= x <= 1000000 and 0 <= y <= 1000000):
            return
        self.send(7, TOUCH.pack(action, x, y))
        self.touches += 1

    async def ping(self):
        while self.alive:
            marker = os.urandom(8)
            now = clock()
            self.pings = {k:v for k, v in self.pings.items() if now-v < 10}
            self.pings[marker] = now
            self.send(5, marker)
            await self.writer.drain()
            await asyncio.sleep(1)

    async def read(self, reader):
        while self.alive:
            typ, flags, sid, seq, ts, data = await packet(reader)
            now = clock()
            self.received += 24 + len(data)
            self.types[typ] += 1
            if typ == 5:
                self.send(6, data, sid)
                await self.writer.drain()
            elif typ == 6:
                t = self.pings.pop(data, None)
                if t is not None:
                    self.rtt.append(now-t)
            elif typ == 1:
                with contextlib.suppress(ValueError, UnicodeError, RecursionError):
                    meta = json.loads(data[:65536])
                    if isinstance(meta, dict):
                        self.meta.update(k for k in meta if re.fullmatch(r'[a-zA-Z_]{1,24}', k) and len(self.meta) < 24)
            elif typ == 2 and data:
                data, fmt = annex(data)
                self.packaging[fmt] += 1
                self.vbytes += len(data)
                if self.vtime is not None:
                    self.gaps.append(now-self.vtime)
                self.vtime = now
                if self.first_video is None:
                    self.first_video = ms(now-self.start)
                for nal in START.finditer(data):
                    if nal.end() < len(data):
                        n = data[nal.end()] & 31
                        self.nals[n] += 1
                        if n == 5 and self.first_idr is None:
                            self.first_idr = ms(now-self.start)
                if self.probe and (self.first_idr is not None or flags & 2):
                    await self.probe.feed(data)
                if self.ui:
                    self.ui.media(typ, flags, sid, seq, ts, data)
            elif typ == 3:
                if sid not in self.audio and len(self.audio) < 16:
                    self.audio[sid] = AudioStats()
                if sid in self.audio:
                    await self.audio[sid].update(flags, data, self.verify)
                    if self.ui:
                        self.ui.media(typ, flags, sid, seq, ts, data)
            if sum(self.types.values()) % 32 == 0:
                await asyncio.sleep(0)

    def report(self, state='running'):
        now = clock()
        elapsed = max(now-self.last_report, .00001)
        frames = self.probe.frames if self.probe else 0
        result = dict(state=state, elapsed_s=round(now-self.start, 3),
                      mbps=round((self.received-self.last_bytes)*8/elapsed/1e6, 3),
                      received_bytes=self.received, packets=dict(self.types),
                      video_bytes=self.vbytes, video_formats=dict(self.packaging), nal=dict(self.nals),
                      first_video_ms=self.first_video, first_idr_ms=self.first_idr,
                      video_packet_interval_ms=sample_stats(self.gaps), ping_rtt_ms=sample_stats(self.rtt),
                      touches_sent=self.touches, audio={k:v.info() for k,v in self.audio.items()},
                      meta_keys=sorted(self.meta))
        if self.probe:
            result.update(self.probe.info())
            if state == 'running':
                result['decode_fps'] = round((frames-self.last_decode)/elapsed, 2)
        self.last_report, self.last_bytes, self.last_decode = now, self.received, frames
        return result

    async def close(self):
        self.alive = False
        self.writer.close()
        with contextlib.suppress(ConnectionError, asyncio.TimeoutError):
            await asyncio.wait_for(self.writer.wait_closed(), .5)
        probes = [self.probe] + [v.probe for v in self.audio.values()]
        await asyncio.gather(*(p.close() for p in probes if p))


async def report_loop(session):
    while session.alive:
        await asyncio.sleep(1)
        info = session.report()
        emit(**info)
        if session.ui:
            session.ui.info(info)


async def run(args):
    ui = None
    if not args.headless:
        from webui import Console
        ui = Console()
        await ui.start(args.web_port)
        emit(state='ui', url=f'http://127.0.0.1:{args.web_port}/')
    verify = not args.no_verify and bool(shutil.which('ffmpeg'))
    emit(state='waiting', port=args.port, ffmpeg=verify)
    end = clock() + args.seconds if args.seconds else float('inf')
    retry = 0
    try:
        while clock() < end:
            try:
                reader, writer = await asyncio.open_connection(HOST, args.port)
            except OSError:
                await asyncio.sleep(.4)
                continue
            writer.get_extra_info('socket').setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            session = Session(writer, verify, ui)
            if ui:
                ui.connected(session)
            session.request_key()
            emit(state='connected', port=args.port)
            jobs = [asyncio.create_task(report_loop(session))]
            if not args.no_ping:
                jobs.append(asyncio.create_task(session.ping()))
            reason = 'finished'
            try:
                await asyncio.wait_for(session.read(reader), max(.01, end-clock()) if args.seconds else None)
            except asyncio.TimeoutError:
                reason = 'duration'
            except (ConnectionError, asyncio.IncompleteReadError, ValueError, OSError) as e:
                reason = type(e).__name__
            finally:
                for job in jobs:
                    job.cancel()
                await asyncio.gather(*jobs, return_exceptions=True)
                await session.close()
                if ui:
                    ui.disconnected()
                info = session.report('summary')
                emit(reason=reason, **info)
            if args.once or reason == 'duration':
                break
            retry = min(4, retry+1) if not session.received else 0
            await asyncio.sleep(.25 * 2 ** retry)
    finally:
        if ui:
            await ui.close()


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--port', type=int, default=27487)
    cli.add_argument('--web-port', type=int, default=27488)
    cli.add_argument('--headless', action='store_true')
    cli.add_argument('--seconds', type=float, default=0, help='overall timeout, including wait for source')
    cli.add_argument('--once', action='store_true', help='exit on disconnect')
    cli.add_argument('--no-verify', action='store_true', help='disable FFmpeg decode probe')
    cli.add_argument('--no-ping', action='store_true')
    args = cli.parse_args()
    if not (1 <= args.port <= 65535 and 1 <= args.web_port <= 65535 and args.seconds >= 0 and args.port != args.web_port):
        cli.error('invalid ports or duration')
    try:
        asyncio.run(run(args))
    except KeyboardInterrupt:
        pass
