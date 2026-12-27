#!/usr/bin/env python3
"""Point-to-point AOA bulk transport for macOS. Only the chosen phone is eligible."""
import argparse
import contextlib
import dataclasses
import plistlib
import socket
import subprocess
import sys
import threading
import time

AOA = {(0x18D1, 0x2D00), (0x18D1, 0x2D01)}
WINDOW = 16384
STRINGS = ("DriveLink", "Bridge", "Local display bridge", "1.0", "", "DriveLink-Mac-1")

def log(*items):
    print(time.strftime("%H:%M:%S"), *items, flush=True, file=sys.stderr)

class Stop(RuntimeError):
    """Mismatch or a target that must not be touched."""

class Detached(Stop):
    """The selected phone is absent. The launcher may retry the same identity."""

@dataclasses.dataclass(frozen=True)
class Identity:
    location: int
    vendor: int
    product: int
    address: int
    @property
    def accessory(self):
        return (self.vendor, self.product) in AOA

def select_target(tree, serial, location):
    # Read cached IOKit registry properties first. Do not open each device for identification.
    def walk(nodes):
        for entry in nodes:
            yield entry
            yield from walk(entry.get("IORegistryEntryChildren", []))
    matches = set()
    for entry in walk(tree):
        if entry.get("locationID") != location or not entry.get("idVendor"):
            continue
        if "USB Address" not in entry or "bInterfaceNumber" in entry:
            continue
        value = entry.get("kUSBSerialNumberString") or entry.get("USB Serial Number")
        if not value:
            continue  # object may not be ready during re-enumeration
        if value != serial:
            raise Stop("Serial mismatch at the specified location. No fallback.")
        if entry.get("bDeviceClass") == 9:
            raise Stop("Target is a hub")
        matches.add(Identity(location, entry["idVendor"], entry["idProduct"], entry["USB Address"]))
    if len(matches) > 1:
        raise Stop("Ambiguous device at requested port")
    return next(iter(matches), None)

def registry(serial, loc):
    data = subprocess.check_output(["/usr/sbin/ioreg", "-a", "-r", "-c", "IOUSBHostDevice"], timeout=4)
    return select_target(plistlib.loads(data), serial, loc)

def lookup(identity, usb):
    candidates = [
        d for d in usb.find(find_all=True, idVendor=identity.vendor, idProduct=identity.product)
        if d.address == identity.address
    ]
    if len(candidates) > 1:
        # USB addresses can coincide across buses. Fall back to the cached topology only.
        path = tuple(int(c, 16) for c in f"{identity.location & 0xffffff:06x}".rstrip("0"))
        candidates = [d for d in candidates if d.bus == identity.location >> 24 and d.port_numbers == path]
    if len(candidates) > 1:
        raise Stop("Ambiguous USB address")
    return candidates[0] if candidates else None

def accessory_endpoints(configuration):
    candidates = []
    for iface in configuration:
        code = (iface.bInterfaceClass, iface.bInterfaceSubClass, iface.bInterfaceProtocol)
        if code != (255, 255, 0) or iface.bAlternateSetting != 0:
            continue  # never claim Android Debug Bridge ff/42/01
        bulk = [e.bEndpointAddress for e in iface if (e.bmAttributes & 3) == 2]
        ins = [a for a in bulk if a & 128]
        outs = [a for a in bulk if not (a & 128)]
        if len(ins) == len(outs) == 1:
            candidates.append((iface.bInterfaceNumber, ins[0], outs[0]))
    if len(candidates) != 1:
        raise Stop("Expected exactly one ff/ff/00 AOA interface with bulk IN and OUT")
    return candidates[0]

def start_accessory(dev):
    reply = bytes(dev.ctrl_transfer(0xc0, 51, 0, 0, 2, timeout=1500))
    version = int.from_bytes(reply, "little")
    if len(reply) != 2 or version not in (1, 2):
        raise Stop("Phone did not report AOA v1 or v2")
    log(f"GET_PROTOCOL={version}; sending DriveLink / Bridge / 1.0")
    for index, label in enumerate(STRINGS):
        if not label:
            continue
        data = label.encode("utf8") + b"\x00"
        n = dev.ctrl_transfer(0x40, 52, 0, index, data, timeout=1200)
        if n != len(data):
            raise Stop(f"Short accessory string transfer at index {index}")
    dev.ctrl_transfer(0x40, 53, 0, 0, b"", timeout=1500)

def open_target(args, backend, util, core):
    # At most one mode-switch per invocation. Never reset USB or set configuration.
    deadline = time.monotonic() + args.wait
    changed = False
    last = "phone not visible at that serial and location"
    while time.monotonic() < deadline:
        identity = registry(args.serial, args.location)
        if not identity or (changed and not identity.accessory):
            time.sleep(.3)
            continue
        dev = lookup(identity, backend)
        if dev is None:
            last = f"IOKit found {identity.vendor:04x}:{identity.product:04x}, libusb did not match address {identity.address}"
            time.sleep(.25)
            continue
        keep = False
        try:
            if registry(args.serial, args.location) != identity:
                continue
            log(f"Matched location {identity.location:#010x}, {identity.vendor:04x}:{identity.product:04x}, address {identity.address}")
            if identity.accessory:
                number, ep_in, ep_out = accessory_endpoints(dev.get_active_configuration())
                if registry(args.serial, args.location) != identity:
                    continue
                try:
                    util.claim_interface(dev, number)
                except core.USBError as exc:
                    if getattr(exc, 'backend_error_code', None) == -4:
                        raise
                    raise Stop(f"AOA interface {number} unavailable: {exc}. Check if another Mac app owns AOA. No reset/detach attempted.") from exc
                keep = True
                log(f"AOA claimed interface {number}, IN={ep_in:#04x}, OUT={ep_out:#04x}")
                return dev, number, ep_in, ep_out, identity
            if args.no_switch:
                raise Stop("Accessory not active; --no-switch was specified")
            try:
                start_accessory(dev)
            except core.USBError as e:
                if getattr(e, 'backend_error_code', None) != -4:
                    raise
                log("Phone detached during AOA request. Checking re-enumeration.")
            changed = True
            last = "no matching AOA re-enumeration on original port"
            log("Waiting for re-enumeration as 18d1:2d00 or 18d1:2d01")
            deadline = time.monotonic() + args.wait
        finally:
            if not keep:
                util.dispose_resources(dev)
        time.sleep(.45)
    if registry(args.serial, args.location) is None:
        raise Detached(last)
    raise Stop(last)

def write_all(dev, ep_out, payload):
    offset = 0
    while offset < len(payload):
        n = min(WINDOW, len(payload) - offset)
        if n < WINDOW and n % 64 == 0:
            n -= 1
        count = dev.write(ep_out, payload[offset:offset+n], timeout=1200)
        if count <= 0 or count > n:
            raise Stop("Invalid USB OUT completion")
        offset += count

def relay(viewer, dev, ep_in, ep_out, timeout_error):
    end = threading.Event()
    rx = tx = 0
    errors = []
    viewer.settimeout(1.5)
    def controls():
        nonlocal tx
        try:
            while not end.is_set():
                try:
                    data = viewer.recv(WINDOW)
                except socket.timeout:
                    continue
                if not data:
                    return
                write_all(dev, ep_out, data)
                tx += len(data)
        except Exception as exc:
            if not end.is_set():
                errors.append(exc)
        finally:
            end.set()
    uplink = threading.Thread(target=controls, name="viewer-to-accessory", daemon=True)
    uplink.start()
    mark = time.monotonic()
    try:
        while not end.is_set():
            try:
                chunk = dev.read(ep_in, WINDOW, timeout=500)
            except timeout_error:
                chunk = b''
            if chunk and not end.is_set():
                viewer.sendall(chunk)
                rx += len(chunk)
                if rx == len(chunk):
                    log("First accessory bytes:", rx)
            if time.monotonic()-mark > 5:
                log(f"USB IN {rx} B, OUT {tx} B")
                mark = time.monotonic()
    finally:
        end.set()
        with contextlib.suppress(OSError):
            viewer.shutdown(socket.SHUT_RDWR)
        uplink.join()
        log(f"Viewer closed. USB IN {rx} B OUT {tx} B")
    if errors:
        raise errors[0]
    return rx, tx

def run(args):
    import libusb_package
    import usb.core
    import usb.util
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as server:
        server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        server.bind(('127.0.0.1', args.port))
        server.listen(1)
        server.settimeout(2.0)
        log(f"Listening on 127.0.0.1:{args.port}; single viewer")
        dev, number, ep_in, ep_out, identity = open_target(args, libusb_package, usb.util, usb.core)
        try:
            while True:
                try:
                    conn, _ = server.accept()
                except socket.timeout:
                    if registry(args.serial, args.location) != identity:
                        raise Detached("Target detached")
                    continue
                with conn:
                    if registry(args.serial, args.location) != identity:
                        raise Detached("Target changed before session")
                    log("Viewer connected")
                    conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                    try:
                        relay(conn, dev, ep_in, ep_out, usb.core.USBTimeoutError)
                    except (ConnectionError, socket.timeout, usb.core.USBTimeoutError) as error:
                        log("Viewer transport:", error)
                if args.once:
                    return
        finally:
            with contextlib.suppress(usb.core.USBError):
                usb.util.release_interface(dev, number)
            usb.util.dispose_resources(dev)

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--serial", required=True, help="Exact 8 SE USB serial, case-sensitive")
    p.add_argument("--location", required=True, type=lambda x:int(x,16), help="Exact macOS locationID in hex")
    p.add_argument("--port", type=int, default=27487)
    p.add_argument("--wait", type=float, default=20.0)
    p.add_argument("--no-switch", action="store_true", help="Require device already in accessory mode")
    p.add_argument("--once", action="store_true", help="Exit when viewer disconnects")
    args = p.parse_args()
    if not args.serial.strip() or not 0 < args.location < 2**32 or not 0 < args.port < 65536 or not 0 < args.wait <= 300:
        p.error("invalid serial, location, port, or wait time")
    try:
        run(args)
    except KeyboardInterrupt:
        return 0
    except Exception as e:
        log(type(e).__name__, e)
        if isinstance(e, Detached):
            return 75
        # libusb may report NO_DEVICE, IO or PIPE on unplug. A different phone
        # at the original location is a hard failure, even during disconnect.
        code = getattr(e, 'backend_error_code', None)
        if code in (-4, -1, -9):
            try:
                current = registry(args.serial, args.location)
            except Exception as mismatch:
                log(type(mismatch).__name__, mismatch)
                return 1
            if current is None or code == -4:
                return 75
        return 1
    return 0

if __name__ == '__main__':
    sys.exit(main())
