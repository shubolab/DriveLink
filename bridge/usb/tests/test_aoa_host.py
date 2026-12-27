"""Offline contract tests. Do not enumerate, open, or write any real USB devices."""
import os
from pathlib import Path
import sys
import threading
import unittest
from types import SimpleNamespace
from unittest.mock import Mock,patch
sys.path.insert(0,str(Path(__file__).resolve().parent.parent))
import aoa_host as host

class Endpoint:
    def __init__(self, n, typ=2):
        self.bEndpointAddress = n
        self.bmAttributes = typ

class Interface(list):
    bInterfaceClass = 255
    bAlternateSetting = 0
    def __init__(self,n,subclass,protocol,endpoints):
        super().__init__(Endpoint(e) for e in endpoints)
        self.bInterfaceNumber = n
        self.bInterfaceSubClass = subclass
        self.bInterfaceProtocol = protocol

class UsbTest(unittest.TestCase):
    def test_exact_registry(self):
        dev={"locationID":0x110000,"idVendor":0x18d1,"idProduct":0x2d01,"USB Address":7,
             "kUSBSerialNumberString":"phone"}
        another=dict(dev, locationID=0x120000, kUSBSerialNumberString='other')
        tree=[{"IORegistryEntryChildren":[dev,another]},dev,another]
        identity=host.select_target(tree,"phone",0x110000)
        self.assertTrue(identity.accessory)
        self.assertEqual(identity.address,7)
        with self.assertRaises(host.Stop):host.select_target(tree,"other",0x110000)
        self.assertIsNone(host.select_target(tree,"phone",0x130000))
        with self.assertRaises(host.Stop):host.select_target([dev,dict(dev,idVendor=123)],"phone",0x110000)

    def test_lookup_iso(self):
        good=SimpleNamespace(address=9,bus=0,port_numbers=(1,1))
        other=SimpleNamespace(address=9,bus=0,port_numbers=(1,2))
        backend=Mock()
        backend.find.return_value=[other,good]
        self.assertIs(host.lookup(host.Identity(0x110000,0x18d1,0x2d01,9),backend),good)
        backend.find.return_value=[other,other]
        self.assertIsNone(host.lookup(host.Identity(0x110000,0x18d1,0x2d01,9),backend))

    def test_endpoints(self):
        adb=Interface(2,0x42,1,[0x81,1]);aoa=Interface(5,0xff,0,[0x83,3])
        self.assertEqual(host.accessory_endpoints([adb,aoa]),(5,0x83,3))
        with self.assertRaises(host.Stop):host.accessory_endpoints([adb])
        with self.assertRaises(host.Stop):host.accessory_endpoints([aoa,aoa])
        with self.assertRaises(host.Stop):host.accessory_endpoints([Interface(3,255,0,[128,129])])

    def test_switch(self):
        dev=Mock()
        def transfer(kind,req,val,idx,data,timeout):
            self.assertEqual(val,0)
            if req==51:
                self.assertEqual((kind,idx,data),(0xc0,0,2))
                return bytes([2,0])
            self.assertEqual(kind,0x40)
            if req==52:
                self.assertEqual(data,host.STRINGS[idx].encode()+b'\0')
                return len(data)
            self.assertEqual((req,idx,data),(53,0,b""))
            return 0
        dev.ctrl_transfer.side_effect=transfer
        host.start_accessory(dev)
        self.assertEqual([call.args[1] for call in dev.ctrl_transfer.call_args_list],[51,52,52,52,52,52,53])
        dev.reset.assert_not_called()
        dev.set_configuration.assert_not_called()

    def test_already_aoa(self):
        dev=Mock(address=7)
        dev.get_active_configuration.return_value=[Interface(0,255,0,[0x81,1]),Interface(1,0x42,1,[0x82,2])]
        backend=Mock();backend.find.return_value=[dev]
        util=Mock();opts=SimpleNamespace(wait=.1,serial="phone",location=0x110000)
        identity=host.Identity(opts.location,0x18d1,0x2d01,7)
        with patch.object(host,'registry',return_value=identity):
            self.assertEqual(host.open_target(opts,backend,util,Mock()),(dev,0,0x81,1,identity))
        util.claim_interface.assert_called_once_with(dev,0)
        dev.reset.assert_not_called()
        dev.set_configuration.assert_not_called()
        dev.ctrl_transfer.assert_not_called()

    def test_write_partial(self):
        for k in (0,1,64,512,16383,16384,16385,300000):
            data=os.urandom(k)
            dst=bytearray()
            def write(ep,chunk,timeout):
                self.assertLessEqual(len(chunk),16384)
                self.assertTrue(len(chunk)==16384 or len(chunk)%64)
                n=min(2231,len(chunk))
                dst.extend(chunk[:n])
                return n
            host.write_all(SimpleNamespace(write=write),1,data)
            self.assertEqual(data,dst)

    def test_relay(self):
        dev,viewer=Mock(),Mock()
        raw=os.urandom(2000)
        ack=os.urandom(64)
        sent=threading.Event()
        uplink=bytearray()
        def write(ep,data,timeout):
            uplink.extend(data)
            return len(data)
        dev.write.side_effect=write
        def recv(n):
            if not sent.is_set():
                self.assertTrue(sent.wait(1))
            if not uplink:return ack
            return b''
        viewer.recv.side_effect=recv
        def read(ep,n,timeout):
            if sent.is_set():raise TimeoutError()
            return raw
        dev.read.side_effect=read
        viewer.sendall.side_effect=lambda data:sent.set()
        self.assertEqual(host.relay(viewer,dev,129,1,TimeoutError),(len(raw),len(ack)))
        self.assertEqual(ack,uplink)
        viewer.sendall.assert_called_once_with(raw)

if __name__=="__main__":unittest.main(verbosity=2)
