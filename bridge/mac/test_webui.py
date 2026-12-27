import asyncio
from pathlib import Path
import struct
import socket
import unittest
import subprocess
import re
import aiohttp
import webui
import test_viewer

class Mock:
    def __init__(self):self.events=[]
    refreshes = 0
    def request_key(self):self.refreshes+=1
    def touch(self,*arg):self.events.append(arg)

class Viewer(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.ui=webui.Console()
        with socket.socket() as s:
            s.bind(('127.0.0.1',0))
            self.port=s.getsockname()[1]
        self.url=f'http://127.0.0.1:{self.port}'
        self.wsurl=self.url+'/live?key='+self.ui.controller
        await self.ui.start(self.port)
        self.client=aiohttp.ClientSession()

    async def asyncTearDown(self):
        await self.client.close()
        await self.ui.close()

    async def test_security(self):
        for opts in [{'Host':'example.invalid'}, {'Sec-Fetch-Site':'cross-site'}]:
            async with self.client.get(self.url, headers=opts) as reply:self.assertEqual(reply.status,403)
        async with self.client.get(self.url) as r:
            page=await r.text()
            self.assertIn(self.ui.controller,page)
            self.assertIn('frame-ancestors',r.headers['Content-Security-Policy'])
            js=page.split('<script nonce=',1)[1].split('>',1)[1].split('</script>',1)[0]
            subprocess.run(['node','--check'],input=js,text=True,check=True)
        for url, origin in [(self.url+'/live',self.url),(self.wsurl,'http://attacker.invalid'),(self.wsurl,None)]:
            with self.assertRaises(aiohttp.WSServerHandshakeError) as e:
                await self.client.ws_connect(url,origin=origin)
            self.assertEqual(e.exception.status,403)

    async def test_data(self):
        mock=Mock()
        self.ui.connected(mock)
        data=test_viewer.fixture()
        frames=[x for x in re.split(rb'(?=\x00\x00\x00\x01\x09)',data) if x]
        params=b''.join(b'\x00\x00\x00\x01'+x for x in webui.NAL_START.split(frames[0]) if x and x[0]&31 in (7,8))
        idr=b''.join(b'\x00\x00\x00\x01'+x for x in webui.NAL_START.split(frames[0]) if x and x[0]&31==5)
        self.ui.media(2,2,0,0,0,params)
        async with self.client.ws_connect(self.wsurl,origin=self.url) as conn:
            with self.assertRaises(aiohttp.WSServerHandshakeError) as e:
                await self.client.ws_connect(self.wsurl,origin=self.url)
            self.assertEqual(e.exception.status,409)
            self.assertEqual((await conn.receive_json())['state'],'connected')
            self.ui.media(2,0,0,0,0,frames[1])
            self.ui.media(2,1,0,1,0,idr)
            raw=await asyncio.wait_for(conn.receive_bytes(),2)
            self.assertEqual(raw[16:],params+idr)
            for i,frame in enumerate(frames[1:]):
                self.ui.media(2,0,0,i+2,1000*i,frame)
            media=raw[16:]+b''.join([(await asyncio.wait_for(conn.receive_bytes(),1))[16:] for i in range(29)])
            result=subprocess.run(['ffmpeg','-loglevel','error','-f','h264','-i','pipe:0','-f','null','-'],input=media,capture_output=True)
            self.assertEqual(result.stderr,b'')
            for a,x,y in [(1,0,0),(0,2000000,1),(0,55,77),(2,200,300),(1,99,500),(0,101,71)]:
                await conn.send_bytes(struct.pack('!iii',a,x,y))
            await asyncio.sleep(.045)
        await asyncio.sleep(.045)
        self.assertEqual(mock.refreshes,1)
        self.assertEqual(mock.events,[(0,55,77),(2,200,300),(1,99,500),(0,101,71),(3,0,0)])

if __name__=='__main__':unittest.main()
