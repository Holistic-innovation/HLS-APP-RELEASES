const fs=require('fs'),vm=require('vm'),assert=require('node:assert/strict')
for(const role of ['Teacher','Administrator','Principal']){
 const src=fs.readFileSync('smoke/'+role+'/app.js','utf8')
 const gate=src.match(/window\.hlsStaffHostIdentity = function \(\) \{[\s\S]*?\n\};/)[0]
 let state={},visible=true,authorised=true
 const scope={window:{},document:{visibilityState:'visible',getElementById:()=>({getClientRects:()=>visible?[{}]:[]})},core:{state:()=>state,authorised:()=>authorised}}
 vm.runInNewContext(gate,scope)
 const call=()=>JSON.parse(JSON.stringify(scope.window.hlsStaffHostIdentity()))
 assert.equal(call(),null)
 state={session:{access_token:'synthetic'},identity:{login_id:'TEST',account_id:'account',school:{id:'school'}}}
 assert.deepEqual(call(),{login:'TEST',account:'account',school:'school'})
 visible=false;assert.equal(call(),null);visible=true
 authorised=false;assert.equal(call(),null);authorised=true
 scope.document.visibilityState='hidden';assert.equal(call(),null);scope.document.visibilityState='visible'
 delete state.identity.account_id;assert.equal(call(),null)
 console.log(role,'6 isolated account-handoff checks passed')
}
