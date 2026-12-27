'use strict';
// Simulate the browser APIs with no real window, USB, network, or audio device.
const vm=require('node:vm'),fs=require('node:fs'),assert=require('node:assert/strict');
const app=fs.readFileSync(__dirname+'/index.html','utf8').split(/<script [^>]*>/)[1].split('</script>')[0];
const elements={},opened=[],received=[],decoded=[];
const mock={
  console,performance,Uint8Array,DataView,ArrayBuffer,Math,Number,JSON,Set,Map,
  setTimeout,clearTimeout,setInterval:()=>{},location:{host:'127.0.0.1:27488'},
  document:{getElementById(id){
    return elements[id] ||= {
      id,width:1280,height:720,classList:{toggle(){},remove(){},add(){}},
      getContext(){return {clearRect(){},drawImage(){}}},setAttribute(){},
      setPointerCapture(){},getBoundingClientRect(){return {left:0,top:0,width:1280,height:960}}
    }
  }},
  WebSocket:class {
    constructor(url){opened.push(this);this.readyState=1;}
    send(arr){const v=new DataView(arr);received.push([0,4,8].map(x=>v.getInt32(x)))}
  },
  VideoDecoder:class{
    constructor(callback){this.cb=callback;this.decodeQueueSize=0;}
    configure(x){assert.equal(x.codec,'avc1.42c01e');this.state="configured";}
    decode(data){
      decoded.push(data.type);
      this.cb.output({displayWidth:1280,displayHeight:720,close(){}});
    }
  },
  EncodedVideoChunk:class {constructor(data){return data;}}
};
mock.window=mock;
vm.runInNewContext(app,mock);
assert.equal(opened.length,1);
const ws=opened[0];
function sendVideo(...bytes){
  const a=new Uint8Array(16+bytes.length);
  a[0]=2;a.set(bytes,16);ws.onmessage({data:a.buffer});
}
sendVideo(0,0,0,1,0x67,0x42,0xc0,0x1e,0,0,1,0x68,2,0,0,0,1,0x65,0x80);
sendVideo(0,0,1,0x65,0x60);
sendVideo(0,0,1,0x41,0x80);
setTimeout(()=>{
  assert.deepEqual(decoded,['key','delta']);
  const screen=elements.screen;
  function p(x,y){return {pointerId:1,clientX:x,clientY:y,button:0,preventDefault(){}}}
  screen.onpointerdown(p(640,480)); // disabled by default
  assert.equal(received.length,0);
  elements.control.onclick();
  screen.onpointerdown(p(640,66)); // touch outside video
  assert.equal(received.length,0);
  screen.onpointerdown(p(640,480));screen.onpointermove(p(1280,840));
  screen.onpointerup(p(-80,-20));
  assert.deepEqual(received,[[0,500000,500000],[2,1000000,1000000],[1,0,0]]);
  screen.onpointerdown(p(640,480));
  screen.onlostpointercapture();
  assert.deepEqual(received.at(-1),[3,500000,500000]);
  console.log('Mock UI passed: key/delta, aggregation, margins, touch enabled, drag, release, cancel');
},30);
