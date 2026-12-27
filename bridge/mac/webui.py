"""Local single-controller WebSocket, with strict Host / Origin and per-run capability."""
import asyncio
import contextlib
import json
from pathlib import Path
import re
import secrets
import struct

try:
    from aiohttp import web, WSMsgType
except ImportError:
    raise SystemExit('网页模式需要 aiohttp。可以在虚拟环境内安装，或加 --headless 使用命令行。')


WS_HEADER = struct.Struct('!BBHIQ')
NAL_START = re.compile(rb'\x00\x00(?:\x00)?\x01')


class Console:
    def __init__(self):
        self.active = self.ws = self.last = None
        self.controller = secrets.token_urlsafe(32)
        self.queue = asyncio.Queue(maxsize=64)
        self.congested = False
        self.reset()

    def reset(self):
        self.params = {}
        self.need_idr = True
        self.bytes_queued = 0
        while not self.queue.empty():
            self.queue.get_nowait()

    async def start(self, port):
        self.host = f'127.0.0.1:{port}'
        self.origin = 'http://' + self.host
        self.page = (Path(__file__).with_name('index.html')).read_text(encoding='utf-8')
        app = web.Application(client_max_size=1024)
        app.add_routes([web.get('/', self.root), web.get('/live', self.live)])
        self.runner = web.AppRunner(app, access_log=None)
        await self.runner.setup()
        self.site = web.TCPSite(self.runner, '127.0.0.1', port)
        await self.site.start()

    async def close(self):
        if self.ws is not None:
            await self.ws.close()
        await self.runner.cleanup()

    async def root(self, request):
        if request.host != self.host or request.headers.get('Sec-Fetch-Site', 'none') not in ('same-origin', 'none'):
            raise web.HTTPForbidden()
        nonce = secrets.token_urlsafe(16)
        return web.Response(text=self.page.replace('%%NONCE%%', nonce).replace('%%KEY%%', self.controller),
                            content_type='text/html',
                            headers={'Cache-Control': 'no-store', 'Referrer-Policy':'no-referrer',
                                     'Content-Security-Policy': "default-src 'none'; frame-ancestors 'none'; "
                                     f"style-src 'nonce-{nonce}'; script-src 'nonce-{nonce}'; "
                                     f"connect-src ws://{self.host}; base-uri 'none'; form-action 'none'",
                                     'X-Frame-Options': 'DENY', 'X-Content-Type-Options':'nosniff'})

    async def sender(self, ws):
        while not ws.closed:
            a = await self.queue.get()
            self.bytes_queued -= len(a)
            if isinstance(a, str):
                await ws.send_str(a)
            else:
                await ws.send_bytes(a)

    async def live(self, request):
        if request.host != self.host or request.headers.get('Origin') != self.origin or request.query.get('key') != self.controller:
            raise web.HTTPForbidden()
        if self.ws is not None:
            raise web.HTTPConflict()
        ws = web.WebSocketResponse(heartbeat=8, compress=False, max_msg_size=256)
        self.ws = ws
        job = None
        pressed = False
        session = None
        try:
            await ws.prepare(request)
            self.need_idr = True
            if self.active:
                self.active.request_key()
            job = asyncio.create_task(self.sender(ws))
            self.info(self.last or {'state': 'connected' if self.active else 'waiting'})
            async for msg in ws:
                if msg.type != WSMsgType.BINARY or len(msg.data) != 12 or not self.active:
                    continue
                action, x, y = struct.unpack('!iii', msg.data)
                if (action not in range(4) or not (0 <= x <= 1000000 and 0 <= y <= 1000000)
                        or self.need_idr or (action and (not pressed or session is not self.active))):
                    continue
                if action == 0:
                    session = self.active
                pressed = action in (0, 2)
                self.active.touch(action, x, y)
        finally:
            if pressed and session is self.active and session:
                session.touch(3, 0, 0)
            if job:
                job.cancel()
                with contextlib.suppress(asyncio.CancelledError, ConnectionError):
                    await job
            self.ws = None
            self.bytes_queued = 0
            while not self.queue.empty():
                self.queue.get_nowait()
        return ws

    def connected(self, active):
        self.active = active
        self.reset()
        self.info({'state': 'connected'})

    def disconnected(self):
        self.active = None
        self.reset()
        self.info({'state': 'waiting'})

    def enqueue(self, data):
        if self.ws is None or not self.ws.prepared:
            return
        if self.queue.full() or self.bytes_queued + len(data) > 5 * 1024 * 1024:
            while not self.queue.empty():
                self.queue.get_nowait()
            self.need_idr = True
            self.bytes_queued = 0
            self.congested = True
            if self.active:
                self.active.request_key()
            return
        self.bytes_queued += len(data)
        self.queue.put_nowait(data)

    def media(self, typ, flags, sid, seq, ts, data):
        if typ == 2:
            # Keep parameter sets across browser reconnects. Never cache a user image.
            is_idr = False
            has_slice = False
            for nal in NAL_START.split(data):
                if not nal:
                    continue
                kind = nal[0] & 31
                has_slice |= kind in (1, 5)
                if kind in (7, 8) and len(nal) < 65536:
                    self.params[kind] = b'\x00\x00\x00\x01'+nal
                elif kind == 5:
                    is_idr = True
            if self.ws is None or not has_slice:
                return
            if is_idr and 7 in self.params and 8 in self.params:
                data = self.params[7]+self.params[8]+data
                self.need_idr = False
                flags |= 1
            elif self.need_idr:
                return
        self.enqueue(WS_HEADER.pack(typ, flags, sid, seq, ts)+data)

    def info(self, info):
        self.last = info
        self.enqueue(json.dumps({**info, 'backpressure': self.congested}))
        self.congested = False
