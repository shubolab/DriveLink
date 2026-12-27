"""Supervise the USB host and browser receiver for a single pre-selected bench phone."""
import argparse
import json
import os
import signal
import socket
import subprocess
import sys
import time
from pathlib import Path
from urllib.request import build_opener, ProxyHandler

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / 'usb'))
import aoa_host

URL = 'http://127.0.0.1:27488/'
def ready():
    try:
        with build_opener(ProxyHandler({})).open(URL,timeout=.8) as result:
            return result.status == 200 and b'<title>DriveLink ' in result.read(450)
    except OSError:
        return False

def open_preview(args):
    print('请保持 USB 数据线连接。用 Chrome 打开', URL, flush=True)
    if not args.no_open:
        subprocess.run(['/usr/bin/open','-a','Google Chrome',URL],check=False)

def start_host(cfg):
    return subprocess.Popen([cfg['usb_python'], '-B', '-u', ROOT/'usb/aoa_host.py',
                             '--serial', cfg['serial'], '--location', cfg['location']],
                            start_new_session=True)

def supervise(children, cfg):
    # Keep viewer.py and its browser WebSocket alive. Only replace our USB child.
    viewer = children[1]
    while viewer.poll() is None:
        code = children[0].poll()
        if code is None:
            time.sleep(.5)
            continue
        if code != 75:
            raise SystemExit('USB 接收已停止。请核对设备身份、原 USB 端口和接口占用。')
        print('8 SE 已断开，保留预览页，等待原机插回原 USB 端口。', flush=True)
        while viewer.poll() is None:
            time.sleep(1)
            try:
                target = aoa_host.registry(cfg['serial'], int(cfg['location'], 16))
            except Exception as error:
                raise SystemExit(f'USB 身份核对失败，已停止。{error}') from error
            if target is not None and viewer.poll() is None:
                print('已找到原机，正在重新连接 USB。', flush=True)
                children[0] = start_host(cfg)
                break
    raise SystemExit('本机预览进程已退出。')

def start(args):
    cfg=json.loads(args.config.read_text())
    if ready():
        print('本机已有预览服务。请只保留一个预览页。')
        open_preview(args)
        return
    for port in (27487,27488):
        with socket.socket() as probe:
            probe.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1)
            try:
                probe.bind(('127.0.0.1',port))
            except OSError:
                raise SystemExit('本地端口 %d 已被占用。本次未操作 USB。'%port)
    children=[]
    def stop(*_):
        raise KeyboardInterrupt
    signal.signal(signal.SIGTERM,stop)
    signal.signal(signal.SIGHUP,stop)
    try:
        print('只连接已登记的 8 SE 和原 USB 端口。请在 8 SE 上打开 DriveLink Bridge 并允许访问配件。')
        children.append(start_host(cfg))
        time.sleep(.35)
        if children[0].poll() not in (None, 75):
            raise SystemExit('请检查 8 SE 和 USB 端口。')
        children.append(subprocess.Popen([sys.executable,'-B','-u',ROOT/'mac/viewer.py'],
                         stdout=(None if getattr(args,"stats",False) else subprocess.DEVNULL),start_new_session=True))
        for _ in range(30):
            if children[0].poll() not in (None, 75) or children[1].poll() is not None:
                raise SystemExit('接收进程已退出。')
            if ready():
                break
            time.sleep(.2)
        else:
            raise SystemExit('等待本机预览页超时。')
        print('关闭这个终端窗口或按 Control+C 结束本次 USB 接收。')
        open_preview(args)
        supervise(children, cfg)
    except KeyboardInterrupt:
        pass
    finally:
        for proc in reversed(children):
            if proc.poll() is None:
                proc.send_signal(signal.SIGINT)
                try:proc.wait(timeout=3)
                except subprocess.TimeoutExpired:proc.terminate();proc.wait(timeout=3)

if __name__ == '__main__':
    p=argparse.ArgumentParser()
    p.add_argument('--config',type=Path,required=True)
    p.add_argument('--no-open',action='store_true')
    p.add_argument('--stats',action='store_true',help='report receiver counters on standard output')
    start(p.parse_args())
