"""Bench test for an idle bridge. Run instead of viewer, after starting aoa_host."""
import asyncio
import os
import socket
from viewer import packet, encode, clock, HOST

async def check():
    reader, writer = await asyncio.open_connection(HOST,27487)
    writer.get_extra_info("socket").setsockopt(socket.IPPROTO_TCP,socket.TCP_NODELAY,1)
    n = total = 0
    try:
        start = clock()
        for batch in range(130):
            sizes = [40, 488, 1000, 2024, 4072, 4095, 4096, 41] if batch == 0 else [4096] * 8
            test = [os.urandom(size) for size in sizes]
            writer.write(b''.join(encode(5, data, sid=1024, seq=n+i) for i, data in enumerate(test)))
            await writer.drain()
            for data in test:
                while True:
                    kind, _, stream, _, _, reply = await asyncio.wait_for(packet(reader), 2)
                    if kind in (2,3,4):
                        raise RuntimeError('Projection active, stop the bulk test')
                    if kind == 6 and stream == 1024:
                        break
                if reply != data:
                    raise RuntimeError('Echo mismatch at packet %d' % n)
                n += 1
                total += len(data)
            if batch==1:
                warm = clock()
                base = total
        duration=clock()-warm
        print('echo_ok=%d payload_each_direction=%d warmup_excluded_bytes=%d seconds=%.4f each_direction_Mbps=%.3f total_elapsed=%.3f' %
              (n,total,base,duration,8*(total-base)/duration/1e6,clock()-start))
    finally:
        writer.close()
        await writer.wait_closed()

if __name__ == '__main__':
    asyncio.run(check())
