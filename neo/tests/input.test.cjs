const {test}=require('node:test');
const assert=require('node:assert/strict');
const {PressedKeys}=require('../src/main/assets/app.js');
test('multi-touch release keeps the other finger active',()=>{const k=new PressedKeys();k.down(11,'W');k.down(22,'R');assert.equal(k.value(),'RW');k.up(11);assert.equal(k.value(),'R');k.up(22);assert.equal(k.value(),'');});
test('two fingers on one key do not release each other',()=>{const k=new PressedKeys();k.down(1,'W');k.down(2,'W');k.up(1);assert.equal(k.value(),'W');});
test('cancel/blur clears touch and keyboard, unrelated keys excluded',()=>{const k=new PressedKeys();k.key('D',true);k.down(4,'R');k.down(5,'Q');assert.equal(k.value(),'DR');k.clear();assert.equal(k.value(),'');});
test('keyboard repeat is idempotent and keyup releases',()=>{const k=new PressedKeys();k.key('W',true);k.key('W',true);assert.equal(k.value(),'W');k.key('W',false);assert.equal(k.value(),'');});
