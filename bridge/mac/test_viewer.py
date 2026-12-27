import asyncio
import json
import os
import re
import struct
import subprocess
import sys
import unittest
import viewer as v


def fixture():
    return subprocess.check_output(['ffmpeg','-hide_banner','-loglevel','error','-f','lavfi','-i','testsrc2=size=320x180:rate=30:duration=1','-c:v','libx264','-preset','ultrafast','-tune','zerolatency','-threads','1','-x264-params','aud=1','-f','h264','-'])


class Data(unittest.IsolatedAsyncioTestCase):
    async def test_resync(self):
        r=asyncio.StreamReader()
        r.feed_data(b'x'*1048574+b'DL')
        p=asyncio.create_task(v.packet(r))
        await asyncio.sleep(.005)
        r.feed_data(v.encode(5,b'ping')[2:])
        self.assertEqual((await p)[-1],b'ping')

    async def test_advanced_audio(self):
        raw=subprocess.check_output(['ffmpeg','-hide_banner','-loglevel','error','-f','lavfi','-i','anullsrc=r=44100:cl=stereo','-t','0.2','-c:a','aac','-f','adts','-'])
        a=v.AudioStats()
        while raw:
            n=((raw[3]&3)<<11)|(raw[4]<<3)|(raw[5]>>5)
            self.assertGreater(n,7)
            await a.update(1,v.AUDIO.pack(44100,2,0)+raw[:n],True)
            raw=raw[n:]
        await a.probe.close()
        self.assertGreater(a.probe.frames,0)
        self.assertEqual(a.probe.frames,a.count)
        self.assertEqual(a.probe.samples,1024*a.count)
        self.assertEqual(a.invalid,0)

    async def test_bad(self):
        r=asyncio.StreamReader()
        r.feed_data(v.HEADER.pack(b'DLB1',1,0,0,0,0,v.LIMIT+1))
        with self.assertRaises(ValueError): await v.packet(r)

    async def test_headers(self):
        source=fixture()
        aus=[x for x in re.split(rb'(?=\x00\x00\x00\x01\x09)',source) if x]
        self.assertEqual(len(aus),30)
        s=v.Session(None,True)
        r=asyncio.StreamReader()
        for i,au in enumerate(aus):
            p=v.encode(2,au,seq=i,ts=33000*i)
            for j in range(0,len(p),199):r.feed_data(p[j:j+199])
        r.feed_data(v.encode(3,v.AUDIO.pack(48000,2,0)+b'\x01\x00\xff\xff'*256,sid=2))
        r.feed_eof()
        with self.assertRaises(asyncio.IncompleteReadError):await s.read(r)
        await s.probe.close()
        self.assertEqual(s.probe.frames,30)
        self.assertEqual(s.probe.dim,'320x180')
        self.assertEqual(s.nals[5],1)
        self.assertEqual(s.audio[2].peak,1)
        self.assertEqual(s.audio[2].nonzero,1)

    async def test_cli(self):
        data=fixture()
        results=[]
        async def serve(r,w):
            refresh=await v.packet(r)
            results.append((refresh[0],refresh[-1]))
            ping=await v.packet(r)
            results.append(ping[0])
            w.write(v.encode(6,ping[-1])+v.encode(5,b'hello')+v.encode(2,data))
            await w.drain()
            reply=await v.packet(r)
            results.append((reply[0],reply[-1]))
            w.close()
        srv=await asyncio.start_server(serve,'127.0.0.1',0)
        p=await asyncio.create_subprocess_exec(sys.executable,'-B','viewer.py','--headless','--port',str(srv.sockets[0].getsockname()[1]),'--seconds','4','--once',stdout=asyncio.subprocess.PIPE)
        stdout,_=await p.communicate()
        stats=json.loads(stdout.splitlines()[-1])
        self.assertEqual(stats['decoded'],30)
        self.assertEqual(stats['ping_rtt_ms']['n'],1)
        self.assertEqual(results,[(8,b""),5,(6,b'hello')])
        srv.close();await srv.wait_closed()


if __name__=='__main__': unittest.main()
