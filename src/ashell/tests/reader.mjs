import assert from "node:assert/strict";
import fs from "node:fs";
const mod = new WebAssembly.Module(fs.readFileSync(process.argv[2] || new URL("../web/reader.wasm",import.meta.url)));
assert.deepEqual(WebAssembly.Module.imports(mod), []);
const api = new WebAssembly.Instance(mod).exports;
function parse(bytes, time=100) {
  const ptr=api.reserve(bytes.length);
  assert.ok(ptr);
  new Uint8Array(api.memory.buffer,ptr,bytes.length).set(bytes);
  const at=api.decode(time);
  return JSON.parse(new TextDecoder().decode(new Uint8Array(api.memory.buffer,at,api.length())));
}
const record=(id,days=45,active=90)=> {
  const pair = [...new TextEncoder().encode("0:1:1:"+id)];
  const bytes=[24,days,40,120,48,1,88,active,96,115,160,6,1,170,6,pair.length,...pair];
  return [10,bytes.length,...bytes];
};
assert.equal(api.reserve(4194305),0);
assert.equal(api.reserve(0),0);
assert.equal(parse([255]).error,"data");
assert.equal(parse(record(3)).friends[0].id,null);
const data = [...record(3),...record(2,50,110),...record("8123456789012345678",3)];
const snapshot = parse(data);
assert.deepEqual(snapshot.friends.map(f=>f.id),["2","3","8123456789012345678"]);
assert.deepEqual(snapshot.friends.map(f=>f.state),["active","fading","fading"]);
assert.equal(parse(data,115).friends.filter(f=>f.state==="restore").length,3);
assert.equal(parse(data,120).friends.length,0);
console.log("WebAssembly decoded private counts, IDs and deadlines without host imports.");
