/*
 * HTML → Markdown used by dsh-tool-web. Locked at dsh-0.3.0-rc.2/package-lock.json.
 * Upstream lib/index.js converter (lines 442–507, 530–673), using its pinned npm packages.
 * esbuild 0.27.4 --platform=node --format=esm --bundle --target=node22 --minify --line-limit=140 --legal-comments=inline
 * turndown@7.2.5 sha512-EKZvCCFHh8sWttpAMs10U6niZFJ2cpz8LkCPlylxoG4JcHF50J7EHnnBW3AY1qXtUMu7kDjCp7dnggB1sIbqEQ==
 *
 * MIT License
 *
 * Copyright (c) 2017 Dom Christie
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 *
 * @mixmark-io/domino@2.3.0 sha512-O6F8Yv5+hw4yegCsSNg52Jc7r3JSL1S5ZnO6uY5AHtEMz0ujWQOwpT43l0TAzW/HoK3HokTsZD32fPqnDl0l7w==
 *
 * The BSD-2-Clause License
 *
 * Copyright (c) 2011 The Mozilla Foundation.
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are
 * met:
 *
 *     Redistributions of source code must retain the above copyright
 *     notice, this list of conditions and the following disclaimer.
 *
 *     Redistributions in binary form must reproduce the above copyright
 *     notice, this list of conditions and the following disclaimer in the
 *     documentation and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS
 * IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED
 * TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A
 * PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT
 * HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL,
 * SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED
 * TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
 * PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
 * LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
 * NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 *
 * ---
 *
 * The MIT License
 *
 * Copyright (c) 2010-2026 Google LLC. https://angular.dev/license
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @joplin/turndown-plugin-gfm@1.0.71 sha512-lzquxBhjG9ad6ykVsUYjs+lQc4Xmh3ob0n+oOUL5cvdQ2xUO0tsAAvIJ8Wm/+Pf59/4NNpmRa/zlbKeYP4XBrw==
 *
 * MIT License
 *
 * Copyright (c) 2017 Dom Christie
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 *
 * @deepseek-ai/dsh-tool-web@0.3.0-rc.2 sha512-zBtS6GjnLLktEV4GgAv+iYTWLy8UJTTiACf9wvPz0KEdSrXZNlb9Iot+PSHSnHtr06rwcAeHP48KSQfh1JalGA==
 *
 * MIT License
 *
 * Copyright (c) 2026 DeepSeek
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 *
 */
var cu=Object.create;var us=Object.defineProperty;var lu=Object.getOwnPropertyDescriptor;var uu=Object.getOwnPropertyNames;var fu=Object.getPrototypeOf,xu=Object.prototype.hasOwnProperty;var S=(e,t)=>()=>(t||e((t={exports:{}}).exports,t),t.exports);var du=(e,t,r,n)=>{if(t&&typeof t=="object"||typeof t=="function")for(let a of uu(t))!xu.call(e,a)&&a!==r&&us(e,a,{get:()=>t[a],enumerable:!(n=
lu(t,a))||n.enumerable});return e};var fs=(e,t,r)=>(r=e!=null?cu(fu(e)):{},du(t||!e||!e.__esModule?us(r,"default",{value:e,enumerable:!0}):r,e));var Ft=S((Bd,xs)=>{"use strict";xs.exports=wt;wt.CAPTURING_PHASE=1;wt.AT_TARGET=2;wt.BUBBLING_PHASE=3;function wt(e,t){if(this.type="",this.
target=null,this.currentTarget=null,this.eventPhase=wt.AT_TARGET,this.bubbles=!1,this.cancelable=!1,this.isTrusted=!1,this.defaultPrevented=
!1,this.timeStamp=Date.now(),this._propagationStopped=!1,this._immediatePropagationStopped=!1,this._initialized=!0,this._dispatching=!1,e&&(this.
type=e),t)for(var r in t)this[r]=t[r]}wt.prototype=Object.create(Object.prototype,{constructor:{value:wt},stopPropagation:{value:function(){
this._propagationStopped=!0}},stopImmediatePropagation:{value:function(){this._propagationStopped=!0,this._immediatePropagationStopped=!0}},
preventDefault:{value:function(){this.cancelable&&(this.defaultPrevented=!0)}},initEvent:{value:function(t,r,n){this._initialized=!0,!this._dispatching&&
(this._propagationStopped=!1,this._immediatePropagationStopped=!1,this.defaultPrevented=!1,this.isTrusted=!1,this.target=null,this.type=t,this.
bubbles=r,this.cancelable=n)}}})});var nn=S((Pd,ds)=>{"use strict";var lr=typeof globalThis<"u"&&globalThis.Event?globalThis.Event:Ft();ds.exports=ur;function ur(e,t){var r;if(typeof Reflect<
"u"&&Reflect.construct)try{r=Reflect.construct(lr,[e||"",t],new.target||ur)}catch{lr.call(this,e,t),r=this}else lr.call(this,e,t),r=this;return r.
view=t&&t.view||null,r.detail=t&&t.detail||0,r}ur.prototype=Object.create(lr.prototype,{constructor:{value:ur,writable:!0,configurable:!0},initUIEvent:{
value:function(e,t,r,n,a){this.initEvent(e,t,r),!this._dispatching&&(this.view=n,this.detail=a)}}});Object.setPrototypeOf&&Object.setPrototypeOf(
ur,lr)});var ps=S((Ud,hs)=>{"use strict";var an=nn(),hu=typeof globalThis<"u"&&globalThis.Event?globalThis.Event:Ft();hs.exports=fr;function fr(e,t){
var r;if(typeof Reflect<"u"&&Reflect.construct)try{r=Reflect.construct(hu,[e||"",t],new.target||fr)}catch{an.call(this,e,t),r=this}else an.call(
this,e,t),r=this;return r.view=t&&t.view||null,r.detail=t&&t.detail||0,r.screenX=t&&t.screenX||0,r.screenY=t&&t.screenY||0,r.clientX=t&&t.clientX||
0,r.clientY=t&&t.clientY||0,r.ctrlKey=!!(t&&t.ctrlKey),r.altKey=!!(t&&t.altKey),r.shiftKey=!!(t&&t.shiftKey),r.metaKey=!!(t&&t.metaKey),r.button=
t&&t.button||0,r.buttons=t&&t.buttons!==void 0?t.buttons:1,r.relatedTarget=t&&t.relatedTarget||null,r}fr.prototype=Object.create(an.prototype,
{constructor:{value:fr,writable:!0,configurable:!0},initMouseEvent:{value:function(e,t,r,n,a,o,l,h,x,g,E,T,N,u,Y){if(this.initEvent(e,t,r),!this.
_dispatching){switch(this.view=n,this.detail=a,this.screenX=o,this.screenY=l,this.clientX=h,this.clientY=x,this.ctrlKey=g,this.altKey=E,this.
shiftKey=T,this.metaKey=N,this.button=u,u){case 0:this.buttons=1;break;case 1:this.buttons=4;break;case 2:this.buttons=2;break;default:this.
buttons=0;break}this.relatedTarget=Y}}},getModifierState:{value:function(e){switch(e){case"Alt":return this.altKey;case"Control":return this.
ctrlKey;case"Shift":return this.shiftKey;case"Meta":return this.metaKey;default:return!1}}}});Object.setPrototypeOf&&Object.setPrototypeOf(fr,
an)});var gs=S((jd,ms)=>{"use strict";var sn=nn(),pu=typeof globalThis<"u"&&globalThis.Event?globalThis.Event:Ft();ms.exports=Xe;function Xe(e,t){
var r;if(typeof Reflect<"u"&&Reflect.construct)try{r=Reflect.construct(pu,[e||"",t],new.target||Xe)}catch{sn.call(this,e,t),r=this}else sn.call(
this,e,t),r=this;return r.view=t&&t.view||null,r.detail=t&&t.detail||0,r.key=t&&t.key||"",r.code=t&&t.code||"",r.location=t&&t.location||0,r.
ctrlKey=!!(t&&t.ctrlKey),r.shiftKey=!!(t&&t.shiftKey),r.altKey=!!(t&&t.altKey),r.metaKey=!!(t&&t.metaKey),r.repeat=!!(t&&t.repeat),r.isComposing=
!!(t&&t.isComposing),r.charCode=t&&t.charCode||0,r.keyCode=t&&t.keyCode||0,r.which=t&&t.which||0,r}Xe.DOM_KEY_LOCATION_STANDARD=0;Xe.DOM_KEY_LOCATION_LEFT=
1;Xe.DOM_KEY_LOCATION_RIGHT=2;Xe.DOM_KEY_LOCATION_NUMPAD=3;Xe.prototype=Object.create(sn.prototype,{constructor:{value:Xe,writable:!0,configurable:!0},
DOM_KEY_LOCATION_STANDARD:{value:0},DOM_KEY_LOCATION_LEFT:{value:1},DOM_KEY_LOCATION_RIGHT:{value:2},DOM_KEY_LOCATION_NUMPAD:{value:3},initKeyboardEvent:{
value:function(e,t,r,n,a,o,l,h,x,g){this.initEvent(e,t,r),!this._dispatching&&(this.view=n||null,this.key=a||"",this.location=o||0,this.ctrlKey=
!!l,this.altKey=!!h,this.shiftKey=!!x,this.metaKey=!!g)}},getModifierState:{value:function(e){switch(e){case"Alt":return this.altKey;case"Co\
ntrol":return this.ctrlKey;case"Shift":return this.shiftKey;case"Meta":return this.metaKey;default:return!1}}}});Object.setPrototypeOf&&Object.
setPrototypeOf(Xe,sn)});var vs=S((Vd,Es)=>{"use strict";Es.exports=ha;var bs=Ft();function ha(e,t){bs.call(this,e,t)}ha.prototype=Object.create(bs.prototype,{constructor:{
value:ha}})});var on=S((Gd,_s)=>{"use strict";_s.exports={Event:typeof globalThis<"u"&&globalThis.Event?globalThis.Event:Ft(),UIEvent:typeof globalThis<"u"&&
globalThis.UIEvent?globalThis.UIEvent:nn(),MouseEvent:typeof globalThis<"u"&&globalThis.MouseEvent?globalThis.MouseEvent:ps(),KeyboardEvent:typeof globalThis<
"u"&&globalThis.KeyboardEvent?globalThis.KeyboardEvent:gs(),CustomEvent:typeof globalThis<"u"&&globalThis.CustomEvent?globalThis.CustomEvent:
vs()}});var cn=S(Ts=>{Ts.isApiWritable=!globalThis.__domino_frozen__});var ne=S(G=>{"use strict";var mu=cn().isApiWritable;G.NAMESPACE={HTML:"http://www.w3.org/1999/xhtml",XML:"http://www.w3.org/XML/1998/namespa\
ce",XMLNS:"http://www.w3.org/2000/xmlns/",MATHML:"http://www.w3.org/1998/Math/MathML",SVG:"http://www.w3.org/2000/svg",XLINK:"http://www.w3.\
org/1999/xlink"};G.IndexSizeError=()=>{throw new DOMException("The index is not in the allowed range","IndexSizeError")};G.HierarchyRequestError=
()=>{throw new DOMException("The node tree hierarchy is not correct","HierarchyRequestError")};G.WrongDocumentError=()=>{throw new DOMException(
"The object is in the wrong Document","WrongDocumentError")};G.InvalidCharacterError=()=>{throw new DOMException("The string contains invali\
d characters","InvalidCharacterError")};G.NoModificationAllowedError=()=>{throw new DOMException("The object cannot be modified","NoModifica\
tionAllowedError")};G.NotFoundError=()=>{throw new DOMException("The object can not be found here","NotFoundError")};G.NotSupportedError=()=>{
throw new DOMException("The operation is not supported","NotSupportedError")};G.InvalidStateError=()=>{throw new DOMException("The object is\
 in an invalid state","InvalidStateError")};G.SyntaxError=()=>{throw new DOMException("The string did not match the expected pattern","Synta\
xError")};G.InvalidModificationError=()=>{throw new DOMException("The object can not be modified in this way","InvalidModificationError")};G.
NamespaceError=()=>{throw new DOMException("The operation is not allowed by Namespaces in XML","NamespaceError")};G.InvalidAccessError=()=>{
throw new DOMException("The object does not support the operation or argument","InvalidAccessError")};G.TypeMismatchError=()=>{throw new DOMException(
"The type of the object does not match the expected type","TypeMismatchError")};G.SecurityError=()=>{throw new DOMException("The operation i\
s insecure","SecurityError")};G.NetworkError=()=>{throw new DOMException("A network error occurred","NetworkError")};G.AbortError=()=>{throw new DOMException(
"The operation was aborted","AbortError")};G.UrlMismatchError=()=>{throw new DOMException("The given URL does not match another URL","URLMis\
matchError")};G.QuotaExceededError=()=>{throw new DOMException("The quota has been exceeded","QuotaExceededError")};G.TimeoutError=()=>{throw new DOMException(
"The operation timed out","TimeoutError")};G.InvalidNodeTypeError=()=>{throw new DOMException("The node is of an invalid type","InvalidNodeT\
ypeError")};G.DataCloneError=()=>{throw new DOMException("The object can not be cloned","DataCloneError")};G.InUseAttributeError=()=>{throw new DOMException(
"The attribute is already in use","InUseAttributeError")};G.nyi=function(){throw new Error("NotYetImplemented")};G.shouldOverride=function(){
throw new Error("Abstract function; should be overriding in subclass.")};G.assert=function(e,t){if(!e)throw new Error("Assertion failed: "+(t||
"")+`
`+new Error().stack)};G.expose=function(e,t){for(var r in e)Object.defineProperty(t.prototype,r,{value:e[r],writable:mu})};G.merge=function(e,t){
for(var r in t)e[r]=t[r]};G.documentOrder=function(e,t){return 3-(e.compareDocumentPosition(t)&6)};G.toASCIILowerCase=function(e){return e.replace(
/[A-Z]+/g,function(t){return t.toLowerCase()})};G.toASCIIUpperCase=function(e){return e.replace(/[a-z]+/g,function(t){return t.toUpperCase()})}});var pa=S((Wd,Ns)=>{"use strict";var ys=on(),Nt=ys.Event,gu=ys.MouseEvent,bu=ne();function lt(e,t,r){if(Object.prototype.hasOwnProperty.call(
e,t))try{e[t]=r;return}catch{}else if(e[t]===r)return;try{Object.defineProperty(e,t,{value:r,configurable:!0,enumerable:!0,writable:!0})}catch{}}
Ns.exports=ws;function ws(){}ws.prototype={addEventListener:function(t,r,n){if(r){n===void 0&&(n=!1),this._listeners||(this._listeners=Object.
create(null)),this._listeners[t]||(this._listeners[t]=[]);for(var a=this._listeners[t],o=0,l=a.length;o<l;o++){var h=a[o];if(h.listener===r&&
h.capture===n)return}var x={listener:r,capture:n};typeof r=="function"&&(x.f=r),a.push(x)}},removeEventListener:function(t,r,n){if(n===void 0&&
(n=!1),this._listeners){var a=this._listeners[t];if(a)for(var o=0,l=a.length;o<l;o++){var h=a[o];if(h.listener===r&&h.capture===n){a.length===
1?this._listeners[t]=void 0:a.splice(o,1);return}}}},dispatchEvent:function(t){return this._dispatchEvent(t,!1)},_dispatchEvent:function(t,r){
typeof r!="boolean"&&(r=!1);function n(T,N){var u=N.type,Y=N.eventPhase;if(lt(N,"currentTarget",T),Y!==Nt.CAPTURING_PHASE&&T._handlers&&T._handlers[u]){
var I=T._handlers[u],M;if(typeof I=="function")M=I.call(N.currentTarget,N);else{var ve=I.handleEvent;if(typeof ve!="function")throw new TypeError(
"handleEvent property of event handler object isnot a function.");M=ve.call(I,N)}N.type==="mouseover"?M===!0&&N.preventDefault():M===!1&&N.preventDefault()}
var B=T._listeners&&T._listeners[u];if(B){B=B.slice();for(var ce=0,de=B.length;ce<de;ce++){if(N._immediatePropagationStopped)return;var j=B[ce];
if(!(Y===Nt.CAPTURING_PHASE&&!j.capture||Y===Nt.BUBBLING_PHASE&&j.capture))if(j.f)j.f.call(N.currentTarget,N);else{var Ce=j.listener.handleEvent;
if(typeof Ce!="function")throw new TypeError("handleEvent property of event listener object is not a function.");Ce.call(j.listener,N)}}}}if((t.
_initialized===!1||t._dispatching)&&bu.InvalidStateError(),!("_immediatePropagationStopped"in t)&&typeof t.stopImmediatePropagation=="functi\
on"){var a=t.stopImmediatePropagation;t._immediatePropagationStopped=!1;try{Object.defineProperty(t,"stopImmediatePropagation",{value:function(){
this._propagationStopped=!0,this._immediatePropagationStopped=!0,a.call(this)},configurable:!0,writable:!0})}catch{}}lt(t,"isTrusted",r),t._dispatching=
!0,lt(t,"target",this);for(var o=[],l=this.parentNode;l;l=l.parentNode)o.push(l);function h(T){return!!(T._propagationStopped||T.cancelBubble)}
lt(t,"eventPhase",Nt.CAPTURING_PHASE);for(var x=o.length-1;x>=0&&!h(t);x--)n(o[x],t);if(h(t)||(lt(t,"eventPhase",Nt.AT_TARGET),n(this,t)),t.
bubbles&&!h(t)){lt(t,"eventPhase",Nt.BUBBLING_PHASE);for(var g=0,E=o.length;g<E&&!h(t);g++)n(o[g],t)}if(t._dispatching=!1,lt(t,"eventPhase",
Nt.AT_TARGET),lt(t,"currentTarget",null),r&&!t.defaultPrevented&&t instanceof gu)switch(t.type){case"mousedown":this._armed={x:t.clientX,y:t.
clientY,t:t.timeStamp};break;case"mouseout":case"mouseover":this._armed=null;break;case"mouseup":this._isClick(t)&&this._doClick(t),this._armed=
null;break}return!t.defaultPrevented},_isClick:function(e){return this._armed!==null&&e.type==="mouseup"&&e.isTrusted&&e.button===0&&e.timeStamp-
this._armed.t<1e3&&Math.abs(e.clientX-this._armed.x)<10&&Math.abs(e.clientY-this._armed.Y)<10},_doClick:function(e){if(!this._click_in_progress){
this._click_in_progress=!0;for(var t=this;t&&!t._post_click_activation_steps;)t=t.parentNode;t&&t._pre_click_activation_steps&&t._pre_click_activation_steps();
var r=this.ownerDocument.createEvent("MouseEvent");r.initMouseEvent("click",!0,!0,this.ownerDocument.defaultView,1,e.screenX,e.screenY,e.clientX,
e.clientY,e.ctrlKey,e.altKey,e.shiftKey,e.metaKey,e.button,null);var n=this._dispatchEvent(r,!0);t&&(n?t._post_click_activation_steps&&t._post_click_activation_steps(
r):t._cancelled_activation_steps&&t._cancelled_activation_steps())}},_setEventHandler:function(t,r){this._handlers||(this._handlers=Object.create(
null)),this._handlers[t]=r},_getEventHandler:function(t){return this._handlers&&this._handlers[t]||null}}});var ma=S((Xd,Ss)=>{"use strict";var $e=ne(),Ne=Ss.exports={valid:function(e){return $e.assert(e,"list falsy"),$e.assert(e._previousSibling,"\
previous falsy"),$e.assert(e._nextSibling,"next falsy"),!0},insertBefore:function(e,t){$e.assert(Ne.valid(e)&&Ne.valid(t));var r=e,n=e._previousSibling,
a=t,o=t._previousSibling;r._previousSibling=o,n._nextSibling=a,o._nextSibling=r,a._previousSibling=n,$e.assert(Ne.valid(e)&&Ne.valid(t))},replace:function(e,t){
$e.assert(Ne.valid(e)&&(t===null||Ne.valid(t))),t!==null&&Ne.insertBefore(t,e),Ne.remove(e),$e.assert(Ne.valid(e)&&(t===null||Ne.valid(t)))},
remove:function(e){$e.assert(Ne.valid(e));var t=e._previousSibling;if(t!==e){var r=e._nextSibling;t._nextSibling=r,r._previousSibling=t,e._previousSibling=
e._nextSibling=e,$e.assert(Ne.valid(e))}}}});var ln=S(Ea=>{"use strict";Ea.isValidName=Nu;Ea.isValidQName=Su;var Eu=/^[_:A-Za-z][-.:\w]+$/,vu=/^([_A-Za-z][-.\w]+|[_A-Za-z][-.\w]+:[_A-Za-z][-.\w]+)$/,
xr="_A-Za-z\xC0-\xD6\xD8-\xF6\xF8-\u02FF\u0370-\u037D\u037F-\u1FFF\u200C-\u200D\u2070-\u218F\u2C00-\u2FEF\u3001-\uD7FF\uF900-\uFDCF\uFDF0-\uFFFD",
dr="-._A-Za-z0-9\xB7\xC0-\xD6\xD8-\xF6\xF8-\u02FF\u0300-\u037D\u037F-\u1FFF\u200C\u200D\u203F\u2040\u2070-\u218F\u2C00-\u2FEF\u3001-\uD7FF\uF900-\uFDCF\uFDF0-\uFFFD",
St="["+xr+"]["+dr+"]*",ga=xr+":",ba=dr+":",_u=new RegExp("^["+ga+"]["+ba+"]*$"),Tu=new RegExp("^("+St+"|"+St+":"+St+")$"),Cs=/[\uD800-\uDB7F\uDC00-\uDFFF]/,
As=/[\uD800-\uDB7F\uDC00-\uDFFF]/g,ks=/[\uD800-\uDB7F][\uDC00-\uDFFF]/g;xr+="\uD800-\u{EFC00}-\uDFFF";dr+="\uD800-\u{EFC00}-\uDFFF";St="["+xr+
"]["+dr+"]*";ga=xr+":";ba=dr+":";var yu=new RegExp("^["+ga+"]["+ba+"]*$"),wu=new RegExp("^("+St+"|"+St+":"+St+")$");function Nu(e){if(Eu.test(
e)||_u.test(e))return!0;if(!Cs.test(e)||!yu.test(e))return!1;var t=e.match(As),r=e.match(ks);return r!==null&&2*r.length===t.length}function Su(e){
if(vu.test(e)||Tu.test(e))return!0;if(!Cs.test(e)||!wu.test(e))return!1;var t=e.match(As),r=e.match(ks);return r!==null&&2*r.length===t.length}});var _a=S(va=>{"use strict";var Ds=ne();va.property=function(e){if(Array.isArray(e.type)){var t=Object.create(null);e.type.forEach(function(a){
typeof a=="string"?t[a]=a:t[a.value]=a.alias});var r=e.missing;r===void 0&&(r=null);var n=e.invalid;return n===void 0&&(n=r),{get:function(){
var a=this._getattr(e.name);return a===null?r:(a=t[a.toLowerCase()],a!==void 0?a:n!==null?n:a)},set:function(a){e.nullable&&a==null?this.removeAttribute(
e.name):this._setattr(e.name,a)}}}else{if(e.type===Boolean)return{get:function(){return this.hasAttribute(e.name)},set:function(a){a?this._setattr(
e.name,""):this.removeAttribute(e.name)}};if(e.type===Number||e.type==="long"||e.type==="unsigned long"||e.type==="limited unsigned long wit\
h fallback")return Cu(e);if(!e.type||e.type===String)return{get:function(){return this._getattr(e.name)||""},set:function(a){e.treatNullAsEmptyString&&
a===null&&(a=""),this._setattr(e.name,a)}};if(typeof e.type=="function")return e.type(e.name,e)}throw new Error("Invalid attribute definitio\
n")};function Cu(e){var t;typeof e.default=="function"?t=e.default:typeof e.default=="number"?t=function(){return e.default}:t=function(){Ds.
assert(!1,typeof e.default)};var r=e.type==="unsigned long",n=e.type==="long",a=e.type==="limited unsigned long with fallback",o=e.min,l=e.max,
h=e.setmin;return o===void 0&&(r&&(o=0),n&&(o=-2147483648),a&&(o=1)),l===void 0&&(r||n||a)&&(l=2147483647),{get:function(){var x=this._getattr(
e.name),g=e.float?parseFloat(x):parseInt(x,10);if(x===null||!isFinite(g)||o!==void 0&&g<o||l!==void 0&&g>l)return t.call(this);if(r||n||a){if(!/^[ \t\n\f\r]*[-+]?[0-9]/.
test(x))return t.call(this);g=g|0}return g},set:function(x){e.float||(x=Math.floor(x)),h!==void 0&&x<h&&Ds.IndexSizeError(e.name+" set to "+
x),r?x=x<0||x>2147483647?t.call(this):x|0:a?x=x<1||x>2147483647?t.call(this):x|0:n&&(x=x<-2147483648||x>2147483647?t.call(this):x|0),this._setattr(
e.name,String(x))}}}va.registerChangeHandler=function(e,t,r){var n=e.prototype;Object.prototype.hasOwnProperty.call(n,"_attributeChangeHandl\
ers")||(n._attributeChangeHandlers=Object.create(n._attributeChangeHandlers||null)),n._attributeChangeHandlers[t]=r}});var Ms=S((Zd,Ls)=>{"use strict";Ls.exports=class extends Array{constructor(t){if(super(t&&t.length||0),t)for(var r in t)this[r]=t[r]}item(t){
return this[t]||null}}});var Is=S((Jd,Os)=>{"use strict";function Au(e){return this[e]||null}function ku(e){return e||(e=[]),e.item=Au,e}Os.exports=ku});var Ct=S((eh,qs)=>{"use strict";var Ta;try{Ta=Ms()}catch{Ta=Is()}qs.exports=Ta});var Rs=S((th,Fs)=>{"use strict";Fs.exports=Hs;var Du=ue();function Hs(e,t){this.root=e,this.filter=t,this.lastModTime=e.lastModTime,this.done=
!1,this.cache=[],this.traverse()}Hs.prototype=Object.create(Object.prototype,{length:{get:function(){return this.checkcache(),this.done||this.
traverse(),this.cache.length}},item:{value:function(e){return this.checkcache(),!this.done&&e>=this.cache.length&&this.traverse(),this.cache[e]}},
checkcache:{value:function(){if(this.lastModTime!==this.root.lastModTime){for(var e=this.cache.length-1;e>=0;e--)this[e]=void 0;this.cache.length=
0,this.done=!1,this.lastModTime=this.root.lastModTime}}},traverse:{value:function(e){e!==void 0&&e++;for(var t;(t=this.next())!==null;)if(this[this.
cache.length]=t,this.cache.push(t),e&&this.cache.length===e)return;this.done=!0}},next:{value:function(){var e=this.cache.length===0?this.root:
this.cache[this.cache.length-1],t;for(e.nodeType===Du.DOCUMENT_NODE?t=e.documentElement:t=e.nextElement(this.root);t;){if(this.filter(t))return t;
t=t.nextElement(this.root)}return null}}})});var wa=S((rh,Us)=>{"use strict";var ya=ne();Us.exports=Ps;function Ps(e,t){this._getString=e,this._setString=t,this._length=0,this._lastStringValue=
"",this._update()}Object.defineProperties(Ps.prototype,{length:{get:function(){return this._length}},item:{value:function(e){var t=Rt(this);
return e<0||e>=t.length?null:t[e]}},contains:{value:function(e){e=String(e);var t=Rt(this);return t.indexOf(e)>-1}},add:{value:function(){for(var e=Rt(
this),t=0,r=arguments.length;t<r;t++){var n=hr(arguments[t]);e.indexOf(n)<0&&e.push(n)}this._update(e)}},remove:{value:function(){for(var e=Rt(
this),t=0,r=arguments.length;t<r;t++){var n=hr(arguments[t]),a=e.indexOf(n);a>-1&&e.splice(a,1)}this._update(e)}},toggle:{value:function(t,r){
return t=hr(t),this.contains(t)?r===void 0||r===!1?(this.remove(t),!1):!0:r===void 0||r===!0?(this.add(t),!0):!1}},replace:{value:function(t,r){
String(r)===""&&ya.SyntaxError(),t=hr(t),r=hr(r);var n=Rt(this),a=n.indexOf(t);if(a<0)return!1;var o=n.indexOf(r);return o<0?n[a]=r:a<o?(n[a]=
r,n.splice(o,1)):n.splice(a,1),this._update(n),!0}},toString:{value:function(){return this._getString()}},value:{get:function(){return this.
_getString()},set:function(e){this._setString(e),this._update()}},_update:{value:function(e){e?(Bs(this,e),this._setString(e.join(" ").trim())):
Bs(this,Rt(this)),this._lastStringValue=this._getString()}}});function Bs(e,t){var r=e._length,n;for(e._length=t.length,n=0;n<t.length;n++)e[n]=
t[n];for(;n<r;n++)e[n]=void 0}function hr(e){return e=String(e),e===""&&ya.SyntaxError(),/[ \t\r\n\f]/.test(e)&&ya.InvalidCharacterError(),e}
function Lu(e){for(var t=e._length,r=Array(t),n=0;n<t;n++)r[n]=e[n];return r}function Rt(e){var t=e._getString();if(t===e._lastStringValue)return Lu(
e);var r=t.replace(/(^[ \t\r\n\f]+)|([ \t\r\n\f]+$)/g,"");if(r==="")return[];var n=Object.create(null);return r.split(/[ \t\r\n\f]+/g).filter(
function(a){var o="$"+a;return n[o]?!1:(n[o]=!0,!0)})}});var dn=S((Ut,Ws)=>{"use strict";var un=Object.create(null,{location:{get:function(){throw new Error("window.location is not supported.")}}}),
Mu=function(e,t){return e.compareDocumentPosition(t)},Ou=function(e,t){return Mu(e,t)&2?1:-1},xn=function(e){for(;(e=e.nextSibling)&&e.nodeType!==
1;);return e},Pt=function(e){for(;(e=e.previousSibling)&&e.nodeType!==1;);return e},Iu=function(e){if(e=e.firstChild)for(;e.nodeType!==1&&(e=
e.nextSibling););return e},qu=function(e){if(e=e.lastChild)for(;e.nodeType!==1&&(e=e.previousSibling););return e},Bt=function(e){if(!e.parentNode)
return!1;var t=e.parentNode.nodeType;return t===1||t===9},js=function(e){if(!e)return e;var t=e[0];return t==='"'||t==="'"?(e[e.length-1]===
t?e=e.slice(1,-1):e=e.slice(1),e.replace(D.str_escape,function(r){var n=/^\\(?:([0-9A-Fa-f]+)|([\r\n\f]+))/.exec(r);if(!n)return r.slice(1);
if(n[2])return"";var a=parseInt(n[1],16);return String.fromCodePoint?String.fromCodePoint(a):String.fromCharCode(a)})):D.ident.test(e)?ut(e):
e},ut=function(e){return e.replace(D.escape,function(t){var r=/^\\([0-9A-Fa-f]+)/.exec(t);if(!r)return t[1];var n=parseInt(r[1],16);return String.
fromCodePoint?String.fromCodePoint(n):String.fromCharCode(n)})},Hu=(function(){return Array.prototype.indexOf?Array.prototype.indexOf:function(e,t){
for(var r=this.length;r--;)if(this[r]===t)return r;return-1}})(),Gs=function(e,t){var r=D.inside.source.replace(/</g,e).replace(/>/g,t);return new RegExp(
r)},be=function(e,t,r){return e=e.source,e=e.replace(t,r.source||r),new RegExp(e)},Vs=function(e,t){return e.replace(/^(?:\w+:\/\/|\/+)/,"").
replace(/(?:\/+|\/*#.*?)$/,"").split("/",t).join("/")},Fu=function(e,t){var r=e.replace(/\s+/g,""),n;return r==="even"?r="2n+0":r==="odd"?r=
"2n+1":r.indexOf("n")===-1&&(r="0n"+r),n=/^([+-])?(\d+)?n([+-])?(\d+)?$/.exec(r),{group:n[1]==="-"?-(n[2]||1):+(n[2]||1),offset:n[4]?n[3]===
"-"?-n[4]:+n[4]:0}},Na=function(e,t,r){var n=Fu(e),a=n.group,o=n.offset,l=r?qu:Iu,h=r?Pt:xn;return function(x){if(Bt(x))for(var g=l(x.parentNode),
E=0;g;){if(t(g,x)&&E++,g===x)return E-=o,a&&E?E%a===0&&E<0==a<0:!E;g=h(g)}}},ie={"*":(function(){return function(){return!0}})(),type:function(e){
return e=e.toLowerCase(),function(t){return t.nodeName.toLowerCase()===e}},attr:function(e,t,r,n){return t=zs[t],function(a){var o;switch(e){case"\
for":o=a.htmlFor;break;case"class":o=a.className,o===""&&a.getAttribute("class")==null&&(o=null);break;case"href":case"src":o=a.getAttribute(
e,2);break;case"title":o=a.getAttribute("title")||null;break;case"id":case"lang":case"dir":case"accessKey":case"hidden":case"tabIndex":case"\
style":if(a.getAttribute){o=a.getAttribute(e);break}default:if(a.hasAttribute&&!a.hasAttribute(e))break;o=a[e]!=null?a[e]:a.getAttribute&&a.
getAttribute(e);break}if(o!=null)return o=o+"",n&&(o=o.toLowerCase(),r=r.toLowerCase()),t(o,r)}},":first-child":function(e){return!Pt(e)&&Bt(
e)},":last-child":function(e){return!xn(e)&&Bt(e)},":only-child":function(e){return!Pt(e)&&!xn(e)&&Bt(e)},":nth-child":function(e,t){return Na(
e,function(){return!0},t)},":nth-last-child":function(e){return ie[":nth-child"](e,!0)},":root":function(e){return e.ownerDocument.documentElement===
e},":empty":function(e){return!e.firstChild},":not":function(e){var t=Ca(e);return function(r){return!t(r)}},":first-of-type":function(e){if(Bt(
e)){for(var t=e.nodeName;e=Pt(e);)if(e.nodeName===t)return;return!0}},":last-of-type":function(e){if(Bt(e)){for(var t=e.nodeName;e=xn(e);)if(e.
nodeName===t)return;return!0}},":only-of-type":function(e){return ie[":first-of-type"](e)&&ie[":last-of-type"](e)},":nth-of-type":function(e,t){
return Na(e,function(r,n){return r.nodeName===n.nodeName},t)},":nth-last-of-type":function(e){return ie[":nth-of-type"](e,!0)},":checked":function(e){
return!!(e.checked||e.selected)},":indeterminate":function(e){return!ie[":checked"](e)},":enabled":function(e){return!e.disabled&&e.type!=="\
hidden"},":disabled":function(e){return!!e.disabled},":target":function(e){return e.id===un.location.hash.substring(1)},":focus":function(e){
return e===e.ownerDocument.activeElement},":is":function(e){return Ca(e)},":matches":function(e){return ie[":is"](e)},":nth-match":function(e,t){
var r=e.split(/\s*,\s*/),n=r.shift(),a=Ca(r.join(","));return Na(n,a,t)},":nth-last-match":function(e){return ie[":nth-match"](e,!0)},":link\
s-here":function(e){return e+""==un.location+""},":lang":function(e){return function(t){for(;t;){if(t.lang)return t.lang.indexOf(e)===0;t=t.
parentNode}}},":dir":function(e){return function(t){for(;t;){if(t.dir)return t.dir===e;t=t.parentNode}}},":scope":function(e,t){var r=t||e.ownerDocument;
return r.nodeType===9?e===r.documentElement:e===r},":any-link":function(e){return typeof e.href=="string"},":local-link":function(e){if(e.nodeName)
return e.href&&e.host===un.location.host;var t=+e+1;return function(r){if(r.href){var n=un.location+"",a=r+"";return Vs(n,t)===Vs(a,t)}}},":\
default":function(e){return!!e.defaultSelected},":valid":function(e){return e.willValidate||e.validity&&e.validity.valid},":invalid":function(e){
return!ie[":valid"](e)},":in-range":function(e){return e.value>e.min&&e.value<=e.max},":out-of-range":function(e){return!ie[":in-range"](e)},
":required":function(e){return!!e.required},":optional":function(e){return!e.required},":read-only":function(e){if(e.readOnly)return!0;var t=e.
getAttribute("contenteditable"),r=e.contentEditable,n=e.nodeName.toLowerCase();return n=n!=="input"&&n!=="textarea",(n||e.disabled)&&t==null&&
r!=="true"},":read-write":function(e){return!ie[":read-only"](e)},":hover":function(){throw new Error(":hover is not supported.")},":active":function(){
throw new Error(":active is not supported.")},":link":function(){throw new Error(":link is not supported.")},":visited":function(){throw new Error(
":visited is not supported.")},":column":function(){throw new Error(":column is not supported.")},":nth-column":function(){throw new Error("\
:nth-column is not supported.")},":nth-last-column":function(){throw new Error(":nth-last-column is not supported.")},":current":function(){
throw new Error(":current is not supported.")},":past":function(){throw new Error(":past is not supported.")},":future":function(){throw new Error(
":future is not supported.")},":contains":function(e){return function(t){var r=t.innerText||t.textContent||t.value||"";return r.indexOf(e)!==
-1}},":has":function(e){return function(t){return Ks(e,t).length>0}}},zs={"-":function(){return!0},"=":function(e,t){return e===t},"*=":function(e,t){
return e.indexOf(t)!==-1},"~=":function(e,t){if(t==="")return!1;var r,n,a,o;for(n=0;;n=r+1){if(r=e.indexOf(t,n),r===-1)return!1;if(a=e[r-1],
o=e[r+t.length],(!a||a===" ")&&(!o||o===" "))return!0}},"|=":function(e,t){var r=e.indexOf(t),n;if(r===0)return n=e[r+t.length],n==="-"||!n},
"^=":function(e,t){return e.indexOf(t)===0},"$=":function(e,t){var r=e.lastIndexOf(t);return r!==-1&&r+t.length===e.length},"!=":function(e,t){
return e!==t}},pr={" ":function(e){return function(t){for(;t=t.parentNode;)if(e(t))return t}},">":function(e){return function(t){if(t=t.parentNode)
return e(t)&&t}},"+":function(e){return function(t){if(t=Pt(t))return e(t)&&t}},"~":function(e){return function(t){for(;t=Pt(t);)if(e(t))return t}},
noop:function(e){return function(t){return e(t)&&t}},ref:function(e,t){var r;function n(a){for(var o=a.ownerDocument,l=o.getElementsByTagName(
"*"),h=l.length;h--;)if(r=l[h],n.test(a))return r=null,!0;r=null}return n.combinator=function(a){if(!(!r||!r.getAttribute)){var o=r.getAttribute(
t)||"";if(o[0]==="#"&&(o=o.substring(1)),o===a.id&&e(r))return r}},n}},D={escape:/\\(?:[^0-9A-Fa-f\r\n]|(?:[0-9A-Fa-f]{6}|[0-9A-Fa-f]{1,5}(?![0-9A-Fa-f]))[\r\n\t ]?)/g,
str_escape:/(escape)|\\(\n|\r\n?|\f)/g,nonascii:/[\u00A0-\uFFFF]/,cssid:/(?:(?!-?[0-9])(?:escape|nonascii|[-_a-zA-Z0-9])+)/,qname:/^ *(cssid|\*)/,
simple:/^(?:([.#]cssid)|pseudo|attr)/,ref:/^ *\/(cssid)\/ */,combinator:/^(?: +([^ \w*.#\\]) +|( )+|([^ \w*.#\\]))(?! *$)/,attr:/^\[(cssid)(?:([^\w]?=)(inside))?\]/,
pseudo:/^(:cssid)(?:\((inside)\))?/,inside:/(?:"(?:\\[\s\S]|[^\\"])*"|'(?:\\[\s\S]|[^\\'])*'|<[^"'>]*>|\\[\s\S]|[^\\"'<>])*\\?/,ident:/^(cssid)$/};
D.cssid=be(D.cssid,"nonascii",D.nonascii);D.cssid=be(D.cssid,"escape",D.escape);D.qname=be(D.qname,"cssid",D.cssid);D.simple=be(D.simple,"cs\
sid",D.cssid);D.ref=be(D.ref,"cssid",D.cssid);D.attr=be(D.attr,"cssid",D.cssid);D.pseudo=be(D.pseudo,"cssid",D.cssid);D.inside=be(D.inside,`\
[^"'>]*`,D.inside);D.attr=be(D.attr,"inside",Gs("\\[","\\]"));D.pseudo=be(D.pseudo,"inside",Gs("\\(","\\)"));D.simple=be(D.simple,"pseudo",D.
pseudo);D.simple=be(D.simple,"attr",D.attr);D.ident=be(D.ident,"cssid",D.cssid);D.str_escape=be(D.str_escape,"escape",D.escape);var mr=function(e){
for(var t=e.trim(),r,n=[],a=[],o,l,h,x,g;t;){if(h=D.qname.exec(t))t=t.substring(h[0].length),l=ut(h[1]),a.push(fn(l,!0));else if(h=D.simple.
exec(t))t=t.substring(h[0].length),l="*",a.push(fn(l,!0)),a.push(fn(h));else throw new SyntaxError("Invalid selector.");for(;h=D.simple.exec(
t);)t=t.substring(h[0].length),a.push(fn(h));if(t[0]==="!"&&(t=t.substring(1),o=Bu(),o.qname=l,a.push(o.simple)),h=D.ref.exec(t)){t=t.substring(
h[0].length),g=pr.ref(Sa(a),ut(h[1])),n.push(g.combinator),a=[];continue}if(h=D.combinator.exec(t)){if(t=t.substring(h[0].length),x=h[1]||h[2]||
h[3],x===","){n.push(pr.noop(Sa(a)));break}}else x="noop";if(!pr[x])throw new SyntaxError("Bad combinator.");n.push(pr[x](Sa(a))),a=[]}return r=
Ru(n),r.qname=l,r.sel=t,o&&(o.lname=r.qname,o.test=r,o.qname=o.qname,o.sel=r.sel,r=o),g&&(g.test=r,g.qname=r.qname,g.sel=r.sel,r=g),r},fn=function(e,t){
if(t)return e==="*"?ie["*"]:ie.type(e);if(e[1])return e[1][0]==="."?ie.attr("class","~=",ut(e[1].substring(1)),!1):ie.attr("id","=",ut(e[1].
substring(1)),!1);if(e[2])return e[3]?ie[ut(e[2])](js(e[3])):ie[ut(e[2])];if(e[4]){var r=e[6],n=/["'\s]I$/i.test(r);if(n){for(var a=r.length-
1;a>0&&/\s/.test(r.charAt(a-1));)a--;r=r.slice(0,a)}return ie.attr(ut(e[4]),e[5]||"-",js(r),n)}throw new SyntaxError("Unknown Selector.")},Sa=function(e){
var t=e.length,r;return t<2?e[0]:function(n){if(n){for(r=0;r<t;r++)if(!e[r](n))return;return!0}}},Ru=function(e){return e.length<2?function(t){
return!!e[0](t)}:function(t){for(var r=e.length;r--;)if(!(t=e[r](t)))return;return!0}},Bu=function(){var e;function t(r){for(var n=r.ownerDocument,
a=n.getElementsByTagName(t.lname),o=a.length;o--;)if(t.test(a[o])&&e===r)return e=null,!0;e=null}return t.simple=function(r){return e=r,!0},
t},Ca=function(e){for(var t=mr(e),r=[t];t.sel;)t=mr(t.sel),r.push(t);return r.length<2?t:function(n){for(var a=r.length,o=0;o<a;o++)if(r[o](
n))return!0}},Ks=function(e,t){for(var r=[],n=mr(e),a=t.getElementsByTagName(n.qname),o=0,l;l=a[o++];)n(l)&&r.push(l);if(n.sel){for(;n.sel;)
for(n=mr(n.sel),a=t.getElementsByTagName(n.qname),o=0;l=a[o++];)n(l)&&Hu.call(r,l)===-1&&r.push(l);r.sort(Ou)}return r};Ws.exports=Ut=function(e,t){
var r,n;if(t.nodeType!==11&&e.indexOf(" ")===-1){if(e[0]==="#"&&t.rooted&&/^#[A-Z_][-A-Z0-9_]*$/i.test(e)&&t.doc._hasMultipleElementsWithId&&
(r=e.substring(1),!t.doc._hasMultipleElementsWithId(r)))return n=t.doc.getElementById(r),n?[n]:[];if(e[0]==="."&&/^\.\w+$/.test(e))return t.
getElementsByClassName(e.substring(1));if(/^\w+$/.test(e))return t.getElementsByTagName(e)}return Ks(e,t)};Ut.selectors=ie;Ut.operators=zs;Ut.
combinators=pr;Ut.matches=function(e,t){var r={sel:t};do if(r=mr(r.sel),r(e))return!0;while(r.sel);return!1}});var hn=S((nh,Ys)=>{"use strict";Ys.exports=$s;var Xs=ue(),Pu=Ct();function $s(){Xs.call(this),this._firstChild=this._childNodes=null}$s.prototype=
Object.create(Xs.prototype,{hasChildNodes:{value:function(){return this._childNodes?this._childNodes.length>0:this._firstChild!==null}},childNodes:{
get:function(){return this._ensureChildNodes(),this._childNodes}},firstChild:{get:function(){return this._childNodes?this._childNodes.length===
0?null:this._childNodes[0]:this._firstChild}},lastChild:{get:function(){var e=this._childNodes,t;return e?e.length===0?null:e[e.length-1]:(t=
this._firstChild,t===null?null:t._previousSibling)}},_ensureChildNodes:{value:function(){if(!this._childNodes){var e=this._firstChild,t=e,r=this.
_childNodes=new Pu;if(e)do r.push(t),t=t._nextSibling;while(t!==e);this._firstChild=null}}},removeChildren:{value:function(){for(var t=this.
rooted?this.ownerDocument:null,r=this.firstChild,n;r!==null;)n=r,r=n.nextSibling,t&&t.mutateRemove(n),n.parentNode=null;this._childNodes?this.
_childNodes.length=0:this._firstChild=null,this.modify()}}})});var pn=S((ah,Qs)=>{"use strict";var Uu=ue(),ju=ma(),Aa=function(e,t){for(var r=e.createDocumentFragment(),n=0;n<t.length;n++){var a=t[n],o=a instanceof
Uu;r.appendChild(o?a:e.createTextNode(String(a)))}return r},Vu={after:{value:function(){var t=Array.prototype.slice.call(arguments),r=this.parentNode,
n=this.nextSibling;if(r!==null){for(;n&&t.some(function(o){return o===n});)n=n.nextSibling;var a=Aa(this.doc,t);r.insertBefore(a,n)}}},before:{
value:function(){var t=Array.prototype.slice.call(arguments),r=this.parentNode,n=this.previousSibling;if(r!==null){for(;n&&t.some(function(l){
return l===n});)n=n.previousSibling;var a=Aa(this.doc,t),o=n?n.nextSibling:r.firstChild;r.insertBefore(a,o)}}},remove:{value:function(){this.
parentNode!==null&&(this.doc&&(this.doc._preremoveNodeIterators(this),this.rooted&&this.doc.mutateRemove(this)),this._remove(),this.parentNode=
null)}},_remove:{value:function(){var t=this.parentNode;t!==null&&(t._childNodes?t._childNodes.splice(this.index,1):t._firstChild===this&&(this.
_nextSibling===this?t._firstChild=null:t._firstChild=this._nextSibling),ju.remove(this),t.modify())}},replaceWith:{value:function(){var t=Array.
prototype.slice.call(arguments),r=this.parentNode,n=this.nextSibling;if(r!==null){for(;n&&t.some(function(o){return o===n});)n=n.nextSibling;
var a=Aa(this.doc,t);this.parentNode===r?r.replaceChild(a,this):r.insertBefore(a,n)}}}};Qs.exports=Vu});var ka=S((ih,Js)=>{"use strict";var Zs=ue(),Gu={nextElementSibling:{get:function(){if(this.parentNode){for(var e=this.nextSibling;e!==null;e=
e.nextSibling)if(e.nodeType===Zs.ELEMENT_NODE)return e}return null}},previousElementSibling:{get:function(){if(this.parentNode){for(var e=this.
previousSibling;e!==null;e=e.previousSibling)if(e.nodeType===Zs.ELEMENT_NODE)return e}return null}}};Js.exports=Gu});var Da=S((sh,to)=>{"use strict";to.exports=eo;var jt=ne();function eo(e){this.element=e}Object.defineProperties(eo.prototype,{length:{get:jt.
shouldOverride},item:{value:jt.shouldOverride},getNamedItem:{value:function(t){return this.element.getAttributeNode(t)}},getNamedItemNS:{value:function(t,r){
return this.element.getAttributeNodeNS(t,r)}},setNamedItem:{value:jt.nyi},setNamedItemNS:{value:jt.nyi},removeNamedItem:{value:function(t){var r=this.
element.getAttributeNode(t);if(r)return this.element.removeAttribute(t),r;jt.NotFoundError()}},removeNamedItemNS:{value:function(t,r){var n=this.
element.getAttributeNodeNS(t,r);if(n)return this.element.removeAttributeNS(t,r),n;jt.NotFoundError()}}})});var Vt=S((oh,so)=>{"use strict";so.exports=xt;var La=ln(),Q=ne(),Re=Q.NAMESPACE,gn=_a(),De=ue(),Ma=Ct(),zu=Fa(),mn=Rs(),Ku=wa(),Oa=dn(),no=hn(),
Wu=pn(),Xu=ka(),ao=Da(),ro=Object.create(null);function xt(e,t,r,n){no.call(this),this.nodeType=De.ELEMENT_NODE,this.ownerDocument=e,this._localName=
t,this.namespaceURI=r,this._prefix=n,this._tagName=void 0,this._attrsByQName=new Map,this._attrsByLName=Object.create(null),this._attrKeys=[]}
function Ia(e,t){if(e.nodeType===De.TEXT_NODE)t.push(e._data);else for(var r=0,n=e.childNodes.length;r<n;r++)Ia(e.childNodes[r],t)}xt.prototype=
Object.create(no.prototype,{localName:{get:function(){return this._localName},set:function(){}},prefix:{get:function(){return this._prefix},
set:function(){}},isHTML:{get:function(){return this.namespaceURI===Re.HTML&&this.ownerDocument.isHTML}},tagName:{get:function(){if(this._tagName===
void 0){var t;if(this.prefix===null?t=this.localName:t=this.prefix+":"+this.localName,this.isHTML){var r=ro[t];r||(ro[t]=r=Q.toASCIIUpperCase(
t)),t=r}this._tagName=t}return this._tagName},set:function(){}},nodeName:{get:function(){return this.tagName}},nodeValue:{get:function(){return null},
set:function(){}},textContent:{get:function(){var e=[];return Ia(this,e),e.join("")},set:function(e){this.removeChildren(),e!=null&&e!==""&&
this._appendChild(this.ownerDocument.createTextNode(e))}},innerText:{get:function(){var e=[];return Ia(this,e),e.join("").replace(/[ \t\n\f\r]+/g,
" ").trim()},set:function(e){this.removeChildren(),e!=null&&e!==""&&this._appendChild(this.ownerDocument.createTextNode(e))}},innerHTML:{get:function(){
return this.serialize()},set:Q.nyi},outerHTML:{get:function(){return zu.serializeOne(this,{nodeType:0})},set:function(e){var t=this.ownerDocument,
r=this.parentNode;if(r!==null){r.nodeType===De.DOCUMENT_NODE&&Q.NoModificationAllowedError(),r.nodeType===De.DOCUMENT_FRAGMENT_NODE&&(r=r.ownerDocument.
createElement("body"));var n=t.implementation.mozHTMLParser(t._address,r);n.parse(e===null?"":String(e),!0),this.replaceWith(n._asDocumentFragment())}}},
_insertAdjacent:{value:function(t,r){var n=!1;switch(t){case"beforebegin":n=!0;case"afterend":var a=this.parentNode;return a===null?null:a.insertBefore(
r,n?this:this.nextSibling);case"afterbegin":n=!0;case"beforeend":return this.insertBefore(r,n?this.firstChild:null);default:return Q.SyntaxError()}}},
insertAdjacentElement:{value:function(t,r){if(r.nodeType!==De.ELEMENT_NODE)throw new TypeError("not an element");return t=Q.toASCIILowerCase(
String(t)),this._insertAdjacent(t,r)}},insertAdjacentText:{value:function(t,r){var n=this.ownerDocument.createTextNode(r);t=Q.toASCIILowerCase(
String(t)),this._insertAdjacent(t,n)}},insertAdjacentHTML:{value:function(t,r){t=Q.toASCIILowerCase(String(t)),r=String(r);var n;switch(t){case"\
beforebegin":case"afterend":n=this.parentNode,(n===null||n.nodeType===De.DOCUMENT_NODE)&&Q.NoModificationAllowedError();break;case"afterbegi\
n":case"beforeend":n=this;break;default:Q.SyntaxError()}(!(n instanceof xt)||n.ownerDocument.isHTML&&n.localName==="html"&&n.namespaceURI===
Re.HTML)&&(n=n.ownerDocument.createElementNS(Re.HTML,"body"));var a=this.ownerDocument.implementation.mozHTMLParser(this.ownerDocument._address,
n);a.parse(r,!0),this._insertAdjacent(t,a._asDocumentFragment())}},children:{get:function(){return this._children||(this._children=new io(this)),
this._children}},attributes:{get:function(){return this._attributes||(this._attributes=new Ha(this)),this._attributes}},firstElementChild:{get:function(){
for(var e=this.firstChild;e!==null;e=e.nextSibling)if(e.nodeType===De.ELEMENT_NODE)return e;return null}},lastElementChild:{get:function(){for(var e=this.
lastChild;e!==null;e=e.previousSibling)if(e.nodeType===De.ELEMENT_NODE)return e;return null}},childElementCount:{get:function(){return this.
children.length}},nextElement:{value:function(e){e||(e=this.ownerDocument.documentElement);var t=this.firstElementChild;if(!t){if(this===e)return null;
t=this.nextElementSibling}if(t)return t;for(var r=this.parentElement;r&&r!==e;r=r.parentElement)if(t=r.nextElementSibling,t)return t;return null}},
getElementsByTagName:{value:function(t){var r;return t?(t==="*"?r=function(){return!0}:this.isHTML?r=Yu(t):r=qa(t),new mn(this,r)):new Ma}},
getElementsByTagNameNS:{value:function(t,r){var n;return t==="*"&&r==="*"?n=function(){return!0}:t==="*"?n=qa(r):r==="*"?n=Qu(t):n=Zu(t,r),new mn(
this,n)}},getElementsByClassName:{value:function(t){if(t=String(t).trim(),t===""){var r=new Ma;return r}return t=t.split(/[ \t\r\n\f]+/),new mn(
this,Ju(t))}},getElementsByName:{value:function(t){return new mn(this,ef(String(t)))}},clone:{value:function(){var t;this.namespaceURI!==Re.
HTML||this.prefix||!this.ownerDocument.isHTML?t=this.ownerDocument.createElementNS(this.namespaceURI,this.prefix!==null?this.prefix+":"+this.
localName:this.localName):t=this.ownerDocument.createElement(this.localName);for(var r=0,n=this._attrKeys.length;r<n;r++){var a=this._attrKeys[r],
o=this._attrsByLName[a],l=o.cloneNode();l._setOwnerElement(t),t._attrsByLName[a]=l,t._addQName(l)}return t._attrKeys=this._attrKeys.concat(),
t}},isEqual:{value:function(t){if(this.localName!==t.localName||this.namespaceURI!==t.namespaceURI||this.prefix!==t.prefix||this._numattrs!==
t._numattrs)return!1;for(var r=0,n=this._numattrs;r<n;r++){var a=this._attr(r);if(!t.hasAttributeNS(a.namespaceURI,a.localName)||t.getAttributeNS(
a.namespaceURI,a.localName)!==a.value)return!1}return!0}},_lookupNamespacePrefix:{value:function(t,r){if(this.namespaceURI&&this.namespaceURI===
t&&this.prefix!==null&&r.lookupNamespaceURI(this.prefix)===t)return this.prefix;for(var n=0,a=this._numattrs;n<a;n++){var o=this._attr(n);if(o.
prefix==="xmlns"&&o.value===t&&r.lookupNamespaceURI(o.localName)===t)return o.localName}var l=this.parentElement;return l?l._lookupNamespacePrefix(
t,r):null}},lookupNamespaceURI:{value:function(t){if((t===""||t===void 0)&&(t=null),this.namespaceURI!==null&&this.prefix===t)return this.namespaceURI;
for(var r=0,n=this._numattrs;r<n;r++){var a=this._attr(r);if(a.namespaceURI===Re.XMLNS&&(a.prefix==="xmlns"&&a.localName===t||t===null&&a.prefix===
null&&a.localName==="xmlns"))return a.value||null}var o=this.parentElement;return o?o.lookupNamespaceURI(t):null}},getAttribute:{value:function(t){
var r=this.getAttributeNode(t);return r?r.value:null}},getAttributeNS:{value:function(t,r){var n=this.getAttributeNodeNS(t,r);return n?n.value:
null}},getAttributeNode:{value:function(t){t=String(t),/[A-Z]/.test(t)&&this.isHTML&&(t=Q.toASCIILowerCase(t));var r=this._attrsByQName.get(
t);return r?(Array.isArray(r)&&(r=r[0]),r):null}},getAttributeNodeNS:{value:function(t,r){t=t==null?"":String(t),r=String(r);var n=this._attrsByLName[t+
"|"+r];return n||null}},hasAttribute:{value:function(t){return t=String(t),/[A-Z]/.test(t)&&this.isHTML&&(t=Q.toASCIILowerCase(t)),this._attrsByQName.
has(t)}},hasAttributeNS:{value:function(t,r){t=t==null?"":String(t),r=String(r);var n=t+"|"+r;return this._attrsByLName[n]!==void 0}},hasAttributes:{
value:function(){return this._numattrs>0}},toggleAttribute:{value:function(t,r){t=String(t),La.isValidName(t)||Q.InvalidCharacterError(),/[A-Z]/.
test(t)&&this.isHTML&&(t=Q.toASCIILowerCase(t));var n=this._attrsByQName.get(t);return n===void 0?r===void 0||r===!0?(this._setAttribute(t,""),
!0):!1:r===void 0||r===!1?(this.removeAttribute(t),!1):!0}},_setAttribute:{value:function(t,r){var n=this._attrsByQName.get(t),a;n?Array.isArray(
n)&&(n=n[0]):(n=this._newattr(t),a=!0),n.value=r,ft(this._attributes,t,n),a&&this._newattrhook&&this._newattrhook(t,r)}},setAttribute:{value:function(t,r){
t=String(t),La.isValidName(t)||Q.InvalidCharacterError(),/[A-Z]/.test(t)&&this.isHTML&&(t=Q.toASCIILowerCase(t)),this._setAttribute(t,String(
r))}},_setAttributeNS:{value:function(t,r,n){var a=r.indexOf(":"),o,l;a<0?(o=null,l=r):(o=r.substring(0,a),l=r.substring(a+1)),(t===""||t===
void 0)&&(t=null);var h=(t===null?"":t)+"|"+l,x=this._attrsByLName[h],g;x||(x=new gr(this,l,o,t),g=!0,this._attrsByLName[h]=x,this._attributes&&
(this._attributes[this._attrKeys.length]=x),this._attrKeys.push(h),this._addQName(x)),x.value=n,g&&this._newattrhook&&this._newattrhook(r,n)}},
setAttributeNS:{value:function(t,r,n){t=t==null||t===""?null:String(t),r=String(r),La.isValidQName(r)||Q.InvalidCharacterError();var a=r.indexOf(
":"),o=a<0?null:r.substring(0,a);(o!==null&&t===null||o==="xml"&&t!==Re.XML||(r==="xmlns"||o==="xmlns")&&t!==Re.XMLNS||t===Re.XMLNS&&!(r==="\
xmlns"||o==="xmlns"))&&Q.NamespaceError(),this._setAttributeNS(t,r,String(n))}},setAttributeNode:{value:function(t){t.ownerElement!==null&&t.
ownerElement!==this&&Q.InUseAttributeError();var r=null,n=this._attrsByQName.get(t.name);if(n){if(Array.isArray(n)||(n=[n]),n.some(function(a){
return a===t}))return t;t.ownerElement!==null&&Q.InUseAttributeError(),n.forEach(function(a){this.removeAttributeNode(a)},this),r=n[0]}return this.
setAttributeNodeNS(t),r}},setAttributeNodeNS:{value:function(t){t.ownerElement!==null&&Q.InUseAttributeError();var r=t.namespaceURI,n=(r===null?
"":r)+"|"+t.localName,a=this._attrsByLName[n];return a&&this.removeAttributeNode(a),t._setOwnerElement(this),this._attrsByLName[n]=t,this._attributes&&
(this._attributes[this._attrKeys.length]=t),this._attrKeys.push(n),this._addQName(t),this._newattrhook&&this._newattrhook(t.name,t.value),a||
null}},removeAttribute:{value:function(t){t=String(t),/[A-Z]/.test(t)&&this.isHTML&&(t=Q.toASCIILowerCase(t));var r=this._attrsByQName.get(t);
if(r){Array.isArray(r)?r.length>2?r=r.shift():(this._attrsByQName.set(t,r[1]),r=r[0]):this._attrsByQName.delete(t);var n=r.namespaceURI,a=(n===
null?"":n)+"|"+r.localName;this._attrsByLName[a]=void 0;var o=this._attrKeys.indexOf(a);this._attributes&&(Array.prototype.splice.call(this.
_attributes,o,1),ft(this._attributes,t,void 0)),this._attrKeys.splice(o,1);var l=r.onchange;r._setOwnerElement(null),l&&l.call(r,this,r.localName,
r.value,null),this.rooted&&this.ownerDocument.mutateRemoveAttr(r)}}},removeAttributeNS:{value:function(t,r){t=t==null?"":String(t),r=String(
r);var n=t+"|"+r,a=this._attrsByLName[n];if(a){this._attrsByLName[n]=void 0;var o=this._attrKeys.indexOf(n);this._attributes&&Array.prototype.
splice.call(this._attributes,o,1),this._attrKeys.splice(o,1),this._removeQName(a);var l=a.onchange;a._setOwnerElement(null),l&&l.call(a,this,
a.localName,a.value,null),this.rooted&&this.ownerDocument.mutateRemoveAttr(a)}}},removeAttributeNode:{value:function(t){var r=t.namespaceURI,
n=(r===null?"":r)+"|"+t.localName;return this._attrsByLName[n]!==t&&Q.NotFoundError(),this.removeAttributeNS(r,t.localName),t}},getAttributeNames:{
value:function(){var t=this;return this._attrKeys.map(function(r){return t._attrsByLName[r].name})}},_getattr:{value:function(t){var r=this.
_attrsByQName.get(t);return r?r.value:null}},_setattr:{value:function(t,r){var n=this._attrsByQName.get(t),a;n||(n=this._newattr(t),a=!0),n.
value=String(r),ft(this._attributes,t,n),a&&this._newattrhook&&this._newattrhook(t,r)}},_newattr:{value:function(t){var r=new gr(this,t,null,
null),n="|"+t;return this._attrsByQName.set(t,r),this._attrsByLName[n]=r,this._attributes&&(this._attributes[this._attrKeys.length]=r),this.
_attrKeys.push(n),r}},_addQName:{value:function(e){var t=e.name,r=this._attrsByQName.get(t);r?Array.isArray(r)?r.push(e):this._attrsByQName.
set(t,[r,e]):this._attrsByQName.set(t,e),ft(this._attributes,t,e)}},_removeQName:{value:function(e){var t=e.name,r=this._attrsByQName.get(t);
if(Array.isArray(r)){var n=r.indexOf(e);Q.assert(n!==-1),r.length===2?(this._attrsByQName.set(t,r[1-n]),ft(this._attributes,t,this._attrsByQName.
get(t))):(r.splice(n,1),this._attributes&&this._attributes[t]===e&&ft(this._attributes,t,r[0]))}else Q.assert(r===e),this._attrsByQName.delete(
t),ft(this._attributes,t,void 0)}},_numattrs:{get:function(){return this._attrKeys.length}},_attr:{value:function(e){return this._attrsByLName[this.
_attrKeys[e]]}},id:gn.property({name:"id"}),className:gn.property({name:"class"}),classList:{get:function(){var e=this;if(this._classList)return this.
_classList;var t=new Ku(function(){return e.className||""},function(r){e.className=r});return this._classList=t,t},set:function(e){this.className=
e}},matches:{value:function(e){return Oa.matches(this,e)}},closest:{value:function(e){var t=this;do{if(t.matches&&t.matches(e))return t;t=t.
parentElement||t.parentNode}while(t!==null&&t.nodeType===De.ELEMENT_NODE);return null}},querySelector:{value:function(e){return Oa(e,this)[0]??
null}},querySelectorAll:{value:function(e){var t=Oa(e,this);return t.item?t:new Ma(t)}}});Object.defineProperties(xt.prototype,Wu);Object.defineProperties(
xt.prototype,Xu);gn.registerChangeHandler(xt,"id",function(e,t,r,n){e.rooted&&(r&&e.ownerDocument.delId(r,e),n&&e.ownerDocument.addId(n,e))});
gn.registerChangeHandler(xt,"class",function(e,t,r,n){e._classList&&e._classList._update()});function gr(e,t,r,n,a){this._localName=t,this._prefix=
r===null||r===""?null:""+r,this.namespaceURI=n===null||n===""?null:""+n,this.data=a,this._setOwnerElement(e)}gr.prototype=Object.create(Object.
prototype,{localName:{get:function(){return this._localName},set:function(){}},prefix:{get:function(){return this._prefix},set:function(){}},
ownerElement:{get:function(){return this._ownerElement}},_setOwnerElement:{value:function(t){this._ownerElement=t,this.prefix===null&&this.namespaceURI===
null&&t?this.onchange=t._attributeChangeHandlers[this.localName]:this.onchange=null}},name:{get:function(){return this.prefix?this.prefix+":"+
this.localName:this.localName}},specified:{get:function(){return!0}},value:{get:function(){return this.data},set:function(e){var t=this.data;
e=e===void 0?"":e+"",e!==t&&(this.data=e,this.ownerElement&&(this.onchange&&this.onchange(this.ownerElement,this.localName,t,e),this.ownerElement.
rooted&&this.ownerElement.ownerDocument.mutateAttr(this,t)))}},cloneNode:{value:function(t){return new gr(null,this.localName,this.prefix,this.
namespaceURI,this.data)}},nodeType:{get:function(){return De.ATTRIBUTE_NODE}},nodeName:{get:function(){return this.name}},nodeValue:{get:function(){
return this.value},set:function(e){this.value=e}},textContent:{get:function(){return this.value},set:function(e){e==null&&(e=""),this.value=
e}},innerText:{get:function(){return this.value},set:function(e){e==null&&(e=""),this.value=e}}});xt._Attr=gr;function $u(e){if(e.length>10)
return!1;var t=e>>>0;return t!==4294967295&&String(t)===e}function ft(e,t,r){e&&!$u(t)&&(e[t]=r)}function Ha(e){ao.call(this,e);var t=this;e.
_attrsByQName.forEach(function(n,a){ft(t,a,n)});for(var r=0;r<e._attrKeys.length;r++)this[r]=e._attrsByLName[e._attrKeys[r]]}Ha.prototype=Object.
create(ao.prototype,{length:{get:function(){return this.element._attrKeys.length},set:function(){}},item:{value:function(e){return e=e>>>0,e>=
this.length?null:this.element._attrsByLName[this.element._attrKeys[e]]}}});globalThis.Symbol?.iterator&&(Ha.prototype[globalThis.Symbol.iterator]=
function(){var e=0,t=this.length,r=this;return{next:function(){return e<t?{value:r.item(e++)}:{done:!0}}}});function io(e){this.element=e,this.
updateCache()}io.prototype=Object.create(Object.prototype,{length:{get:function(){return this.updateCache(),this.childrenByNumber.length}},item:{
value:function(t){return this.updateCache(),this.childrenByNumber[t]||null}},namedItem:{value:function(t){return this.updateCache(),this.childrenByName[t]||
null}},namedItems:{get:function(){return this.updateCache(),this.childrenByName}},updateCache:{value:function(){var t=/^(a|applet|area|embed|form|frame|frameset|iframe|img|object)$/;
if(this.lastModTime!==this.element.lastModTime){this.lastModTime=this.element.lastModTime;for(var r=this.childrenByNumber&&this.childrenByNumber.
length||0,n=0;n<r;n++)this[n]=void 0;this.childrenByNumber=[],this.childrenByName=Object.create(null);for(var a=this.element.firstChild;a!==
null;a=a.nextSibling)if(a.nodeType===De.ELEMENT_NODE){this[this.childrenByNumber.length]=a,this.childrenByNumber.push(a);var o=a.getAttribute(
"id");o&&!this.childrenByName[o]&&(this.childrenByName[o]=a);var l=a.getAttribute("name");l&&this.element.namespaceURI===Re.HTML&&t.test(this.
element.localName)&&!this.childrenByName[l]&&(this.childrenByName[o]=a)}}}}});function qa(e){return function(t){return t.localName===e}}function Yu(e){
var t=Q.toASCIILowerCase(e);return t===e?qa(e):function(r){return r.isHTML?r.localName===t:r.localName===e}}function Qu(e){return function(t){
return t.namespaceURI===e}}function Zu(e,t){return function(r){return r.namespaceURI===e&&r.localName===t}}function Ju(e){return function(t){
return e.every(function(r){return t.classList.contains(r)})}}function ef(e){return function(t){return t.namespaceURI!==Re.HTML?!1:t.getAttribute(
"name")===e}}});var uo=S(Gt=>{"use strict";/**
 * @license
 * Copyright Google LLC All Rights Reserved.
 *
 * Use of this source code is governed by an MIT-style license that can be
 * found in the LICENSE file at https://angular.io/license
 */Object.defineProperty(Gt,"__esModule",{value:!0});Gt.hyphenate=Gt.parse=void 0;function oo(e){return e===32||e===9||e===10||e===13||e===12}
function co(e){return e>=48&&e<=57||e>=65&&e<=70||e>=97&&e<=102}function tf(e){let t=[],r=e.length,n=0,a=0,o=0,l=0,h=0,x=0,g=0,E=0,T=null;for(;n<
r;){let N=e.charCodeAt(n++);if(h!==0){N===92?n<r&&n++:N===h&&(h=0,x=0);continue}switch(N){case 92:if(n<r){let u=e.charCodeAt(n++);if(co(u)){
let Y=1;for(;Y<6&&n<r&&co(e.charCodeAt(n));)n++,Y++;if(n<r){let I=e.charCodeAt(n);I===13&&n+1<r&&e.charCodeAt(n+1)===10?n+=2:oo(I)&&n++}}}x=
-1;break;case 60:n+2<r&&e.charCodeAt(n)===33&&e.charCodeAt(n+1)===45&&e.charCodeAt(n+2)===45&&(n+=3),x=0;break;case 45:x===0&&n+1<r&&e.charCodeAt(
n)===45&&e.charCodeAt(n+1)===62?(n+=2,x=0):x=-1;break;case 35:case 64:x=-1;break;case 47:if(n<r&&e.charCodeAt(n)===42){let u=e.indexOf("*/",
n+1);n=u===-1?r:u+2}x=0;break;case 40:{let u=x===3;if(x=0,u){let Y=n;for(;Y<r&&oo(e.charCodeAt(Y));)Y++;let I=Y<r?e.charCodeAt(Y):0;if(I!==34&&
I!==39){for(n=Y;n<r;){let M=e.charCodeAt(n++);if(M===92)n<r&&n++;else if(M===41)break}break}}a++;break}case 41:a>0&&a--,x=0;break;case 91:o++,
x=0;break;case 93:o>0&&o--,x=0;break;case 123:l++,x=0;break;case 125:l>0&&l--,x=0;break;case 39:h=39,x=0;break;case 34:h=34,x=0;break;case 58:
!T&&a===0&&o===0&&l===0&&(T=lo(e.substring(E,n-1).trim()),g=n),x=0;break;case 59:if(T&&g>0&&a===0&&o===0&&l===0){let u=e.substring(g,n-1).trim();
t.push(T,u),E=n,g=0,T=null}x=0;break;default:if(N>=97&&N<=122||N>=65&&N<=90||N>=48&&N<=57||N===95||N>=128){let u=N|32;x===0&&u===117?x=1:x===
1&&u===114?x=2:x===2&&u===108?x=3:x=-1}else x=0;break}}if(T&&g){let N=e.slice(g).trim();t.push(T,N)}return t}Gt.parse=tf;function lo(e){return e.
replace(/[a-z][A-Z]/g,t=>t.charAt(0)+"-"+t.charAt(1)).toLowerCase()}Gt.hyphenate=lo});var _n=S((lh,mo)=>{"use strict";var{parse:rf}=uo();mo.exports=function(e){let t=new po(e),r={get:function(n,a){return a in n?n[a]:n.getPropertyValue(
fo(a))},has:function(n,a){return!0},set:function(n,a,o){return a in n?n[a]=o:n.setProperty(fo(a),o??void 0),!0}};return new Proxy(t,r)};function fo(e){
return e.replace(/([a-z])([A-Z])/g,"$1-$2").toLowerCase()}function po(e){this._element=e}var Ra="!important",nf=/^(?:--(?:[a-z0-9_-]|[\u00b7\u00c0-\u00d6\u00d8-\u00f6\u00f8-\u037d\u037f-\u1fff\u200c-\u200d\u203f-\u2040\u2070-\u218f\u2c00-\u2fef\u3001-\ud7ff\uf900-\ufdcf\ufdf0-\ufffd]|[\ud800-\udbff][\udc00-\udfff])+|-?[a-z_][a-z0-9_-]*)$/,
af=/^[^;'"()[\]{}\\!]+$/,sf=/[^"\\\n\r\f]+/y,of=/[^'\\\n\r\f]+/y,Ba=/[^'"()\\ \t\n\r\f\x00-\x08\x0b\x0e-\x1f\x7f]+/y;function cf(e){return nf.
test(e)}function Kt(e){return e===32||e===9||e===10||e===13||e===12}function br(e){return e>=48&&e<=57||e>=65&&e<=70||e>=97&&e<=102}function bn(e){
return e>=97&&e<=122||e>=65&&e<=90||e>=48&&e<=57||e===45||e===95}function Ua(e){return e===183||e>=192&&e<=214||e>=216&&e<=246||e>=248&&e<=893||
e>=895&&e<=8191||e===8204||e===8205||e===8255||e===8256||e>=8304&&e<=8591||e>=11264&&e<=12271||e>=12289&&e<=55295||e>=63744&&e<=64975||e>=65008&&
e<=65533}function xo(e){return e>=97&&e<=122||e>=65&&e<=90||e===95}function En(e,t,r){let n=e.charCodeAt(t);if(Ua(n))return!0;if(n>=55296&&n<=
56319&&t+1<r){let a=e.charCodeAt(t+1);return a>=56320&&a<=57343}return!1}function Pa(e,t,r){if(t>=r||e.charCodeAt(t)!==92||t+1>=r)return!1;let n=e.
charCodeAt(t+1);return n!==10&&n!==13&&n!==12}function lf(e,t,r){if(t>=r)return!1;let n=e.charCodeAt(t);if(n===45){if(t+1>=r)return!1;let a=e.
charCodeAt(t+1);return a===45||xo(a)||a>=128&&En(e,t+1,r)||Pa(e,t+1,r)}return xo(n)||n>=128&&En(e,t,r)||Pa(e,t,r)}function ho(e,t,r){for(;t<
r;){let n=e.charCodeAt(t);if(bn(n))t++;else if(n===92){if(t+1>=r)return-1;let a=e.charCodeAt(t+1);if(a===10||a===13||a===12)return-1;t+=2,br(
a)&&(t=vn(e,t,r))}else if(n>=128)if(Ua(n))t++;else if(n>=55296&&n<=56319&&t+1<r){let a=e.charCodeAt(t+1);if(a>=56320&&a<=57343)t+=2;else break}else
break;else break}return t}function vn(e,t,r){let n=1;for(;n<6&&t<r&&br(e.charCodeAt(t));)t++,n++;if(t<r){let a=e.charCodeAt(t);a===13&&t+1<r&&
e.charCodeAt(t+1)===10?t+=2:Kt(a)&&t++}return t}function uf(e,t,r,n){let a=n===34?sf:of;for(t++;t<r;){if(a.lastIndex=t,a.test(e)&&(t=a.lastIndex),
t>=r)return-1;let o=e.charCodeAt(t);if(o===n)return t+1;if(o===92){if(t++,t>=r)return-1;let l=e.charCodeAt(t);l===13&&t+1<r&&e.charCodeAt(t+
1)===10?t+=2:br(l)?t=vn(e,t+1,r):t++}else return-1}return-1}function ff(e,t,r){for(t++;t<r&&Kt(e.charCodeAt(t));)t++;if(t<r&&e.charCodeAt(t)===
41)return t+1;for(;t<r;){if(Ba.lastIndex=t,Ba.test(e)&&(t=Ba.lastIndex),t>=r)return-1;if(e.charCodeAt(t)===92){if(t++,t>=r)return-1;let a=e.
charCodeAt(t);if(a===10||a===13||a===12)return-1;br(a)?t=vn(e,t+1,r):t++}else break}for(;t<r&&Kt(e.charCodeAt(t));)t++;return t<r&&e.charCodeAt(
t)===41?t+1:-1}function xf(e,t,r){return r-t!==9?!1:(e.charCodeAt(t)|32)===105&&(e.charCodeAt(t+1)|32)===109&&(e.charCodeAt(t+2)|32)===112&&
(e.charCodeAt(t+3)|32)===111&&(e.charCodeAt(t+4)|32)===114&&(e.charCodeAt(t+5)|32)===116&&(e.charCodeAt(t+6)|32)===97&&(e.charCodeAt(t+7)|32)===
110&&(e.charCodeAt(t+8)|32)===116}function df(e){if(af.test(e)&&e.indexOf("/*")===-1)return!0;let t=e.length,r=null,n=0,a=!1,o=0;for(;o<t;){
let l=e.charCodeAt(o);if(Kt(l)){for(a=!1,o++;o<t&&Kt(e.charCodeAt(o));)o++;continue}if(l===47&&o+1<t&&e.charCodeAt(o+1)===42){let x=e.indexOf(
"*/",o+2);if(x===-1)return!1;a=!1,o=x+2;continue}if(l===34||l===39){let x=uf(e,o,t,l);if(x===-1)return!1;a=!1,(!r||r.length===0)&&(n=0),o=x;
continue}if(l===59&&(!r||r.length===0))return!1;if(l===40||l===91||l===123){let x=l===40?41:l===91?93:125;r?(r.length===0&&(n=0),r.push(x)):
(r=[x],n=0),a=!1,o++;continue}if(l===41||l===93||l===125){if(!r||r.length===0||r.pop()!==l)return!1;r.length===0&&(n=0),a=!1,o++;continue}if(l===
60&&o+3<t&&e.charCodeAt(o+1)===33&&e.charCodeAt(o+2)===45&&e.charCodeAt(o+3)===45){(!r||r.length===0)&&(n=0),a=!1,o+=4;continue}if(l===45&&o+
2<t&&e.charCodeAt(o+1)===45&&e.charCodeAt(o+2)===62){(!r||r.length===0)&&(n=0),a=!1,o+=3;continue}if(l===35&&o+1<t){let x=e.charCodeAt(o+1);
if(bn(x)||x>=128&&En(e,o+1,t)||Pa(e,o+1,t)){let g=ho(e,o+1,t);if(g===-1)return!1;(!r||r.length===0)&&(n=0),a=!1,o=g;continue}}if(l===64&&lf(
e,o+1,t)){let x=ho(e,o+1,t);if(x===-1)return!1;(!r||r.length===0)&&(n=0),a=!1,o=x;continue}let h=!1;if(bn(l)||l===92?h=!0:l>=128&&(h=En(e,o,
t)),h){let x=o,g=!1;for(;o<t;){let E=e.charCodeAt(o);if(bn(E))o++;else if(E===92){if(o+1>=t)return!1;let T=e.charCodeAt(o+1);if(T===10||T===
13||T===12)return!1;g=!0,o+=2,br(T)&&(o=vn(e,o,t))}else if(E>=128)if(Ua(E))o++;else if(E>=55296&&E<=56319&&o+1<t){let T=e.charCodeAt(o+1);if(T>=
56320&&T<=57343)o+=2;else break}else break;else break}if(o<t&&e.charCodeAt(o)===40){if(g)return!1;if(o-x===3&&(e.charCodeAt(x)|32)===117&&(e.
charCodeAt(x+1)|32)===114&&(e.charCodeAt(x+2)|32)===108){if(a)return!1;a=!1;let E=o+1;for(;E<t&&Kt(e.charCodeAt(E));)E++;let T=E<t?e.charCodeAt(
E):0;if(T===34||T===39){r?(r.length===0&&(n=0),r.push(41)):(r=[41],n=0),o=E;continue}let N=ff(e,o,t);if(N===-1)return!1;(!r||r.length===0)&&
(n=0),o=N;continue}}a=!1,(!r||r.length===0)&&(n===1&&(g||xf(e,x,o))?n=2:n=0);continue}a=l===0||l>=128,(!r||r.length===0)&&(n=l===33?1:0),o++}
return!(r&&r.length!==0||n===2)}function hf(e){let t={property:Object.create(null),priority:Object.create(null)};if(!e)return t;let r=rf(e);
if(r.length<2)return t;for(let n=0;n<r.length;n+=2){let a=r[n],o=r[n+1];if(o.endsWith(Ra)){let l=0,h=o.length-Ra.length-1;for(;h>=0&&o.charCodeAt(
h)===92;)l++,h--;(l&1)===0&&(t.priority[a]="important",o=o.slice(0,-Ra.length).trim())}t.property[a]=o}return t}var zt={};po.prototype=Object.
create(Object.prototype,{_parsed:{get:function(){if(!this._parsedStyles||this.cssText!==this._lastParsedText){var e=this.cssText;this._parsedStyles=
hf(e),this._lastParsedText=e,delete this._names}return this._parsedStyles}},_serialize:{value:function(){var e=this._parsed,t="";for(var r in e.
property)t&&(t+=" "),t+=r+": "+e.property[r],e.priority[r]&&(t+=" !"+e.priority[r]),t+=";";this.cssText=t,this._lastParsedText=t,delete this.
_names}},cssText:{get:function(){return this._element.getAttribute("style")},set:function(e){this._element.setAttribute("style",e)}},length:{
get:function(){return this._names||(this._names=Object.getOwnPropertyNames(this._parsed.property)),this._names.length}},item:{value:function(e){
return this._names||(this._names=Object.getOwnPropertyNames(this._parsed.property)),this._names[e]}},getPropertyValue:{value:function(e){return e=
e.toLowerCase(),this._parsed.property[e]||""}},getPropertyPriority:{value:function(e){return e=e.toLowerCase(),this._parsed.priority[e]||""}},
setProperty:{value:function(e,t,r){if(e=e.toLowerCase(),t==null&&(t=""),r==null&&(r=""),t!==zt&&(t=(""+t).trim(),t==="")){this.removeProperty(
e);return}if(!(r!==""&&r!==zt&&!/^important$/i.test(r))){if(t===zt){var n=this._parsed;if(!n.property[e])return;r!==""?n.priority[e]="import\
ant":delete n.priority[e]}else{if(!cf(e)||!df(t))return;var n=this._parsed;n.property[e]=t,r!==zt&&(r!==""?n.priority[e]="important":n.priority[e]&&
delete n.priority[e])}this._serialize()}}},setPropertyValue:{value:function(e,t){return this.setProperty(e,t,zt)}},setPropertyPriority:{value:function(e,t){
return this.setProperty(e,zt,t)}},removeProperty:{value:function(e){e=e.toLowerCase();var t=this._parsed;e in t.property&&(delete t.property[e],
delete t.priority[e],this._serialize())}}})});var Tn=S((uh,go)=>{"use strict";go.exports=fe;function fe(e){if(!e)return Object.create(fe.prototype);this.url=e.replace(/^[ \t\n\r\f]+|[ \t\n\r\f]+$/g,
"");var t=fe.pattern.exec(this.url);if(t){if(t[2]&&(this.scheme=t[2]),t[4]){var r=t[4].match(fe.userinfoPattern);if(r&&(this.username=r[1],this.
password=r[3],t[4]=t[4].substring(r[0].length)),t[4].match(fe.portPattern)){var n=t[4].lastIndexOf(":");this.host=t[4].substring(0,n),this.port=
t[4].substring(n+1)}else this.host=t[4]}t[5]&&(this.path=t[5]),t[6]&&(this.query=t[7]),t[8]&&(this.fragment=t[9])}}fe.pattern=/^(([^:\/?#]+):)?(\/\/([^\/?#]*))?([^?#]*)(\?([^#]*))?(#(.*))?$/;
fe.userinfoPattern=/^([^@:]*)(:([^@]*))?@/;fe.portPattern=/:\d+$/;fe.authorityPattern=/^[^:\/?#]+:\/\//;fe.hierarchyPattern=/^[^:\/?#]+:\//;
fe.percentEncode=function(t){var r=t.charCodeAt(0);if(r<256)return"%"+r.toString(16);throw Error("can't percent-encode codepoints > 255 yet")};
fe.prototype={constructor:fe,isAbsolute:function(){return!!this.scheme},isAuthorityBased:function(){return fe.authorityPattern.test(this.url)},
isHierarchical:function(){return fe.hierarchyPattern.test(this.url)},toString:function(){var e="";return this.scheme!==void 0&&(e+=this.scheme+
":"),this.isAbsolute()&&(e+="//",(this.username||this.password)&&(e+=this.username||"",this.password&&(e+=":"+this.password),e+="@"),this.host&&
(e+=this.host)),this.port!==void 0&&(e+=":"+this.port),this.path!==void 0&&(e+=this.path),this.query!==void 0&&(e+="?"+this.query),this.fragment!==
void 0&&(e+="#"+this.fragment),e},resolve:function(e){var t=this,r=new fe(e),n=new fe;return r.scheme!==void 0?(n.scheme=r.scheme,n.username=
r.username,n.password=r.password,n.host=r.host,n.port=r.port,n.path=o(r.path),n.query=r.query):(n.scheme=t.scheme,r.host!==void 0?(n.username=
r.username,n.password=r.password,n.host=r.host,n.port=r.port,n.path=o(r.path),n.query=r.query):(n.username=t.username,n.password=t.password,
n.host=t.host,n.port=t.port,r.path?(r.path.charAt(0)==="/"?n.path=o(r.path):(n.path=a(t.path,r.path),n.path=o(n.path)),n.query=r.query):(n.path=
t.path,r.query!==void 0?n.query=r.query:n.query=t.query))),n.fragment=r.fragment,n.toString();function a(l,h){if(t.host!==void 0&&!t.path)return"\
/"+h;var x=l.lastIndexOf("/");return x===-1?h:l.substring(0,x+1)+h}function o(l){if(!l)return l;for(var h="";l.length>0;){if(l==="."||l===".\
."){l="";break}var x=l.substring(0,2),g=l.substring(0,3),E=l.substring(0,4);if(g==="../")l=l.substring(3);else if(x==="./")l=l.substring(2);else if(g===
"/./")l="/"+l.substring(3);else if(x==="/."&&l.length===2)l="/";else if(E==="/../"||g==="/.."&&l.length===3)l="/"+l.substring(4),h=h.replace(
/\/?[^\/]*$/,"");else{var T=l.match(/(\/?([^\/]*))/)[0];h+=T,l=l.substring(T.length)}}return h}}}});var ja=S((fh,bo)=>{"use strict";var se=Tn();bo.exports=Er;function Er(){}Er.prototype=Object.create(Object.prototype,{_url:{get:function(){return new se(
this.href)}},protocol:{get:function(){var e=this._url;return e&&e.scheme?e.scheme+":":":"},set:function(e){var t=this.href,r=new se(t);r.isAbsolute()&&
(e=e.replace(/:+$/,""),e=e.replace(/[^-+\.a-zA-Z0-9]/g,se.percentEncode),e.length>0&&(r.scheme=e,t=r.toString())),this.href=t}},host:{get:function(){
var e=this._url;return e.isAbsolute()&&e.isAuthorityBased()?e.host+(e.port?":"+e.port:""):""},set:function(e){var t=this.href,r=new se(t);r.
isAbsolute()&&r.isAuthorityBased()&&(e=e.replace(/[^-+\._~!$&'()*,;:=a-zA-Z0-9]/g,se.percentEncode),e.length>0&&(r.host=e,delete r.port,t=r.
toString())),this.href=t}},hostname:{get:function(){var e=this._url;return e.isAbsolute()&&e.isAuthorityBased()?e.host:""},set:function(e){var t=this.
href,r=new se(t);r.isAbsolute()&&r.isAuthorityBased()&&(e=e.replace(/^\/+/,""),e=e.replace(/[^-+\._~!$&'()*,;:=a-zA-Z0-9]/g,se.percentEncode),
e.length>0&&(r.host=e,t=r.toString())),this.href=t}},port:{get:function(){var e=this._url;return e.isAbsolute()&&e.isAuthorityBased()&&e.port!==
void 0?e.port:""},set:function(e){var t=this.href,r=new se(t);r.isAbsolute()&&r.isAuthorityBased()&&(e=""+e,e=e.replace(/[^0-9].*$/,""),e=e.
replace(/^0+/,""),e.length===0&&(e="0"),parseInt(e,10)<=65535&&(r.port=e,t=r.toString())),this.href=t}},pathname:{get:function(){var e=this.
_url;return e.isAbsolute()&&e.isHierarchical()?e.path:""},set:function(e){var t=this.href,r=new se(t);r.isAbsolute()&&r.isHierarchical()&&(e.
charAt(0)!=="/"&&(e="/"+e),e=e.replace(/[^-+\._~!$&'()*,;:=@\/a-zA-Z0-9]/g,se.percentEncode),r.path=e,t=r.toString()),this.href=t}},search:{
get:function(){var e=this._url;return e.isAbsolute()&&e.isHierarchical()&&e.query!==void 0?"?"+e.query:""},set:function(e){var t=this.href,r=new se(
t);r.isAbsolute()&&r.isHierarchical()&&(e.charAt(0)==="?"&&(e=e.substring(1)),e=e.replace(/[^-+\._~!$&'()*,;:=@\/?a-zA-Z0-9]/g,se.percentEncode),
r.query=e,t=r.toString()),this.href=t}},hash:{get:function(){var e=this._url;return e==null||e.fragment==null||e.fragment===""?"":"#"+e.fragment},
set:function(e){var t=this.href,r=new se(t);e.charAt(0)==="#"&&(e=e.substring(1)),e=e.replace(/[^-+\._~!$&'()*,;:=@\/?a-zA-Z0-9]/g,se.percentEncode),
r.fragment=e,t=r.toString(),this.href=t}},username:{get:function(){var e=this._url;return e.username||""},set:function(e){var t=this.href,r=new se(
t);r.isAbsolute()&&(e=e.replace(/[\x00-\x1F\x7F-\uFFFF "#<>?`\/@\\:]/g,se.percentEncode),r.username=e,t=r.toString()),this.href=t}},password:{
get:function(){var e=this._url;return e.password||""},set:function(e){var t=this.href,r=new se(t);r.isAbsolute()&&(e===""?r.password=null:(e=
e.replace(/[\x00-\x1F\x7F-\uFFFF "#<>?`\/@\\]/g,se.percentEncode),r.password=e),t=r.toString()),this.href=t}},origin:{get:function(){var e=this.
_url;if(e==null)return"";var t=function(r){var n=[e.scheme,e.host,+e.port||r];return n[0]+"://"+n[1]+(n[2]===r?"":":"+n[2])};switch(e.scheme){case"\
ftp":return t(21);case"gopher":return t(70);case"http":case"ws":return t(80);case"https":case"wss":return t(443);default:return e.scheme+":/\
/"}}}});Er._inherit=function(e){Object.getOwnPropertyNames(Er.prototype).forEach(function(t){if(!(t==="constructor"||t==="href")){var r=Object.
getOwnPropertyDescriptor(Er.prototype,t);Object.defineProperty(e,t,r)}})}});var Va=S((xh,_o)=>{"use strict";var Eo=_a(),pf=cn().isApiWritable;_o.exports=function(e,t,r,n){var a=e.ctor;if(a){var o=e.props||{};if(e.attributes)
for(var l in e.attributes){var h=e.attributes[l];(typeof h!="object"||Array.isArray(h))&&(h={type:h}),h.name||(h.name=l.toLowerCase()),o[l]=
Eo.property(h)}o.constructor={value:a,writable:pf},a.prototype=Object.create((e.superclass||t).prototype,o),e.events&&gf(a,e.events),r[e.name]=
a}else a=t;return(e.tags||e.tag&&[e.tag]||[]).forEach(function(x){n[x]=a}),a};function vo(e,t,r,n){this.body=e,this.document=t,this.form=r,this.
element=n}vo.prototype.build=function(){return()=>{}};function mf(e,t,r,n){var a=e.ownerDocument||Object.create(null),o=e.form||Object.create(
null);e[t]=new vo(n,a,o,e).build()}function gf(e,t){var r=e.prototype;t.forEach(function(n){Object.defineProperty(r,"on"+n,{get:function(){return this.
_getEventHandler(n)},set:function(a){this._setEventHandler(n,a)}}),Eo.registerChangeHandler(e,"on"+n,mf)})}});var _r=S(wn=>{"use strict";var Ga=ue(),To=Vt(),bf=_n(),_e=ne(),yo=ja(),Ef=Va(),Ye=wn.elements={},vr=Object.create(null);wn.createElement=function(e,t,r){
var n=vr[t]||yf;return new n(e,t,r)};function _(e){return Ef(e,y,Ye,vr)}function ee(e){return{get:function(){var t=this._getattr(e);if(t===null)
return"";var r=this.doc._resolve(t);return r===null?t:r},set:function(t){this._setattr(e,t)}}}function yn(e){return{get:function(){var t=this.
_getattr(e);return t===null?null:t.toLowerCase()==="use-credentials"?"use-credentials":"anonymous"},set:function(t){t==null?this.removeAttribute(
e):this._setattr(e,t)}}}var vf=Object.assign(Object.create(null),{button:!0,fieldset:!0,input:!0,output:!0,select:!0,textarea:!0});function _f(e){
return{get:function(){if(this.localName==="input"&&(this.type==="url"||this.type==="email"||this.type==="password"))return!1;var t=this._getattr(
e);return t!==null?t.toLowerCase()!=="off":this.localName in vf&&this.form?this.form.autocorrect:!0},set:function(t){this._setattr(e,t?"on":
"off")}}}var Wt={type:["","no-referrer","no-referrer-when-downgrade","same-origin","origin","strict-origin","origin-when-cross-origin","stri\
ct-origin-when-cross-origin","unsafe-url"],missing:""},Tf={A:!0,LINK:!0,BUTTON:!0,INPUT:!0,SELECT:!0,TEXTAREA:!0,COMMAND:!0},Le=function(e,t,r){
y.call(this,e,t,r),this._form=null},y=wn.HTMLElement=_({superclass:To,name:"HTMLElement",ctor:function(t,r,n){To.call(this,t,r,_e.NAMESPACE.
HTML,n)},props:{dangerouslySetInnerHTML:{set:function(e){this._innerHTML=e}},innerHTML:{get:function(){return this.serialize()},set:function(e){
var t=this.ownerDocument.implementation.mozHTMLParser(this.ownerDocument._address,this);t.parse(e===null?"":String(e),!0);for(var r=this instanceof
vr.template?this.content:this;r.hasChildNodes();)r.removeChild(r.firstChild);r.appendChild(t._asDocumentFragment())}},style:{get:function(){
return this._style||(this._style=new bf(this)),this._style},set:function(e){e==null&&(e=""),this._setattr("style",String(e))}},blur:{value:function(){}},
focus:{value:function(){}},forceSpellCheck:{value:function(){}},click:{value:function(){if(!this._click_in_progress){this._click_in_progress=
!0;try{this._pre_click_activation_steps&&this._pre_click_activation_steps();var e=this.ownerDocument.createEvent("MouseEvent");e.initMouseEvent(
"click",!0,!0,this.ownerDocument.defaultView,1,0,0,0,0,!1,!1,!1,!1,0,null);var t=this.dispatchEvent(e);t?this._post_click_activation_steps&&
this._post_click_activation_steps(e):this._cancelled_activation_steps&&this._cancelled_activation_steps()}finally{this._click_in_progress=!1}}}},
submit:{value:_e.nyi},autoFocus:{get:function(){return this.autofocus},set:function(e){this.autofocus=e}},autoCapitalize:{get:function(){return this.
autocapitalize},set:function(e){this.autocapitalize=e}}},attributes:{title:String,lang:String,dir:{type:["ltr","rtl","auto"],missing:""},draggable:{
type:["true","false"],treatNullAsEmptyString:!0},spellcheck:{type:["true","false"],missing:""},enterKeyHint:{type:["enter","done","go","next",
"previous","search","send"],missing:""},autocapitalize:{type:[{value:"off",alias:"none"},"none",{value:"on",alias:"sentences"},"sentences","\
words","characters",""],missing:"",invalid:"sentences"},autocorrect:_f,autofocus:Boolean,inert:Boolean,inputMode:{type:["none","text","tel",
"url","email","numeric","decimal","search"],missing:""},popover:{type:["auto","manual","hint",{value:"",alias:"auto"}],invalid:"manual",nullable:!0},
accessKey:String,nonce:String,hidden:Boolean,translate:{type:["no","yes"],missing:""},tabIndex:{type:"long",default:function(){return this.tagName in
Tf||this.contentEditable?0:-1}}},events:["abort","canplay","canplaythrough","change","click","contextmenu","cuechange","dblclick","drag","dr\
agend","dragenter","dragleave","dragover","dragstart","drop","durationchange","emptied","ended","input","invalid","keydown","keypress","keyu\
p","loadeddata","loadedmetadata","loadstart","mousedown","mousemove","mouseout","mouseover","mouseup","mousewheel","pause","play","playing",
"progress","ratechange","readystatechange","reset","seeked","seeking","select","show","stalled","submit","suspend","timeupdate","volumechang\
e","waiting","blur","error","focus","load","scroll"]}),yf=_({name:"HTMLUnknownElement",ctor:function(t,r,n){y.call(this,t,r,n)}}),Me={form:{
get:function(){return this._form}}};_({tag:"a",name:"HTMLAnchorElement",ctor:function(t,r,n){y.call(this,t,r,n)},props:{_post_click_activation_steps:{
value:function(e){this.href&&(this.ownerDocument.defaultView.location=this.href)}}},attributes:{href:ee,ping:String,download:String,target:String,
rel:String,media:String,hreflang:String,type:String,referrerPolicy:Wt,coords:String,charset:String,name:String,rev:String,shape:String}});yo.
_inherit(vr.a.prototype);_({tag:"area",name:"HTMLAreaElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{alt:String,target:String,
download:String,rel:String,media:String,href:ee,hreflang:String,type:String,shape:String,coords:String,ping:String,referrerPolicy:Wt,noHref:Boolean}});
yo._inherit(vr.area.prototype);_({tag:"br",name:"HTMLBRElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{clear:String}});_({tag:"\
base",name:"HTMLBaseElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{target:String}});_({tag:"body",name:"HTMLBodyElement",ctor:function(t,r,n){
y.call(this,t,r,n)},events:["afterprint","beforeprint","beforeunload","blur","error","focus","hashchange","load","message","offline","online",
"pagehide","pageshow","popstate","resize","scroll","storage","unload"],attributes:{text:{type:String,treatNullAsEmptyString:!0},link:{type:String,
treatNullAsEmptyString:!0},vLink:{type:String,treatNullAsEmptyString:!0},aLink:{type:String,treatNullAsEmptyString:!0},bgColor:{type:String,
treatNullAsEmptyString:!0},background:String}});_({tag:"button",name:"HTMLButtonElement",ctor:function(t,r,n){Le.call(this,t,r,n)},props:{form:Me.
form},attributes:{name:String,value:String,disabled:Boolean,type:{type:["submit","reset","button","menu"],missing:"submit"},formTarget:String,
command:String,popoverTargetAction:{type:["toggle","show","hide"],missing:"toggle"},formAction:ee,formNoValidate:Boolean,formMethod:{type:["\
get","post","dialog"],invalid:"get",missing:""},formEnctype:{type:["application/x-www-form-urlencoded","multipart/form-data","text/plain"],invalid:"\
application/x-www-form-urlencoded",missing:""}}});_({tag:"dl",name:"HTMLDListElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{compact:Boolean}});
_({tag:"data",name:"HTMLDataElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{value:String}});_({tag:"datalist",name:"HTMLDataLi\
stElement",ctor:function(t,r,n){y.call(this,t,r,n)}});_({tag:"details",name:"HTMLDetailsElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{
open:Boolean,name:String}});_({tag:"div",name:"HTMLDivElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{align:String}});_({tag:"\
embed",name:"HTMLEmbedElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{src:ee,type:String,width:String,height:String,align:String,
name:String}});_({tag:"fieldset",name:"HTMLFieldSetElement",ctor:function(t,r,n){Le.call(this,t,r,n)},props:{form:Me.form,type:{get:function(){
return"fieldset"}}},attributes:{disabled:Boolean,name:String}});_({tag:"form",name:"HTMLFormElement",ctor:function(t,r,n){y.call(this,t,r,n)},
attributes:{action:String,autocomplete:{type:["on","off"],missing:"on"},name:String,acceptCharset:{name:"accept-charset"},target:String,rel:String,
noValidate:Boolean,method:{type:["get","post","dialog"],invalid:"get",missing:"get"},enctype:{type:["application/x-www-form-urlencoded","mul\
tipart/form-data","text/plain"],invalid:"application/x-www-form-urlencoded",missing:"application/x-www-form-urlencoded"},encoding:{name:"enc\
type",type:["application/x-www-form-urlencoded","multipart/form-data","text/plain"],invalid:"application/x-www-form-urlencoded",missing:"app\
lication/x-www-form-urlencoded"}}});_({tag:"hr",name:"HTMLHRElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{align:String,color:String,
noShade:Boolean,size:String,width:String}});_({tag:"head",name:"HTMLHeadElement",ctor:function(t,r,n){y.call(this,t,r,n)}});_({tags:["h1","h\
2","h3","h4","h5","h6"],name:"HTMLHeadingElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{align:String}});_({tag:"html",name:"H\
TMLHtmlElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{xmlns:ee,version:String}});_({tag:"iframe",name:"HTMLIFrameElement",ctor:function(t,r,n){
y.call(this,t,r,n)},attributes:{src:ee,srcdoc:String,name:String,width:String,height:String,seamless:Boolean,allow:Boolean,allowFullscreen:Boolean,
allowUserMedia:Boolean,allowPaymentRequest:Boolean,referrerPolicy:Wt,loading:{type:["eager","lazy"],treatNullAsEmptyString:!0},align:String,
scrolling:String,frameBorder:String,longDesc:ee,marginHeight:{type:String,treatNullAsEmptyString:!0},marginWidth:{type:String,treatNullAsEmptyString:!0}}});
_({tag:"img",name:"HTMLImageElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{alt:String,src:ee,srcset:String,crossOrigin:yn,useMap:String,
isMap:Boolean,sizes:String,height:{type:"unsigned long",default:0},width:{type:"unsigned long",default:0},referrerPolicy:Wt,decoding:{type:[
"sync","async","auto"],missing:"auto"},fetchPriority:{type:["high","low","auto"],missing:"auto"},loading:{type:["eager","lazy"],missing:""},
name:String,lowsrc:ee,align:String,hspace:{type:"unsigned long",default:0},vspace:{type:"unsigned long",default:0},longDesc:ee,border:{type:String,
treatNullAsEmptyString:!0}}});_({tag:"input",name:"HTMLInputElement",ctor:function(t,r,n){Le.call(this,t,r,n)},props:{form:Me.form,_post_click_activation_steps:{
value:function(e){if(this.type==="checkbox")this.checked=!this.checked;else if(this.type==="radio")for(var t=this.form.getElementsByName(this.
name),r=t.length-1;r>=0;r--){var n=t[r];n.checked=n===this}}}},attributes:{name:String,disabled:Boolean,accept:String,alt:String,max:String,
min:String,pattern:String,placeholder:String,step:String,dirName:String,defaultValue:{name:"value"},multiple:Boolean,required:Boolean,readOnly:Boolean,
checked:Boolean,value:{type:String,treatNullAsEmptyString:!0},src:ee,defaultChecked:{name:"checked",type:Boolean},size:{type:"unsigned long",
default:20,min:1,setmin:1},width:{type:"unsigned long",min:0,setmin:0,default:0},height:{type:"unsigned long",min:0,setmin:0,default:0},minLength:{
type:"unsigned long",min:0,setmin:0,default:-1},maxLength:{type:"unsigned long",min:0,setmin:0,default:-1},autocomplete:String,webkitdirectory:Boolean,
type:{type:["text","hidden","search","tel","url","email","password","datetime","date","month","week","time","datetime-local","number","range",
"color","checkbox","radio","file","submit","image","reset","button"],missing:"text"},formTarget:String,formAction:ee,popoverTargetAction:{type:[
"toggle","show","hide"],missing:"toggle"},formNoValidate:Boolean,formMethod:{type:["get","post"],invalid:"get",missing:""},formEnctype:{type:[
"application/x-www-form-urlencoded","multipart/form-data","text/plain"],invalid:"application/x-www-form-urlencoded",missing:""},align:String,
useMap:String}});_({tag:"keygen",name:"HTMLKeygenElement",ctor:function(t,r,n){Le.call(this,t,r,n)},props:{form:Me.form},attributes:{name:String,
disabled:Boolean,challenge:String,keytype:{type:["rsa"],missing:""}}});_({tag:"li",name:"HTMLLIElement",ctor:function(t,r,n){y.call(this,t,r,
n)},attributes:{value:{type:"long",default:0},type:String}});_({tag:"label",name:"HTMLLabelElement",ctor:function(t,r,n){Le.call(this,t,r,n)},
props:{form:Me.form},attributes:{htmlFor:{name:"for",type:String}}});_({tag:"legend",name:"HTMLLegendElement",ctor:function(t,r,n){y.call(this,
t,r,n)},attributes:{align:String}});_({tag:"link",name:"HTMLLinkElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{href:ee,rel:String,
media:String,hreflang:String,type:String,crossOrigin:yn,nonce:String,integrity:String,referrerPolicy:Wt,fetchPriority:{type:["high","low","a\
uto"],missing:"auto"},imageSizes:String,imageSrcset:String,charset:String,rev:String,target:String}});_({tag:"map",name:"HTMLMapElement",ctor:function(t,r,n){
y.call(this,t,r,n)},attributes:{name:String}});_({tag:"menu",name:"HTMLMenuElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{type:{
type:["context","popup","toolbar"],missing:"toolbar"},label:String,compact:Boolean}});_({tag:"meta",name:"HTMLMetaElement",ctor:function(t,r,n){
y.call(this,t,r,n)},attributes:{name:String,content:String,httpEquiv:{name:"http-equiv",type:String},scheme:String}});_({tag:"meter",name:"H\
TMLMeterElement",ctor:function(t,r,n){Le.call(this,t,r,n)},props:{form:Me.form},attributes:{value:{type:Number,float:!0,default:0},min:{type:Number,
float:!0,default:0},max:{type:Number,float:!0,default:1},low:{type:Number,float:!0,default:0},high:{type:Number,float:!0,default:1},optimum:{
type:Number,float:!0,default:.5}}});_({tags:["ins","del"],name:"HTMLModElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{cite:ee,
dateTime:String}});_({tag:"ol",name:"HTMLOListElement",ctor:function(t,r,n){y.call(this,t,r,n)},props:{_numitems:{get:function(){var e=0;return this.
childNodes.forEach(function(t){t.nodeType===Ga.ELEMENT_NODE&&t.tagName==="LI"&&e++}),e}}},attributes:{type:String,reversed:Boolean,start:{type:"\
long",default:function(){return this.reversed?this._numitems:1}},compact:Boolean}});_({tag:"object",name:"HTMLObjectElement",ctor:function(t,r,n){
Le.call(this,t,r,n)},props:{form:Me.form},attributes:{data:ee,type:String,name:String,useMap:String,typeMustMatch:Boolean,width:String,height:String,
align:String,archive:String,code:String,declare:Boolean,hspace:{type:"unsigned long",default:0},standby:String,vspace:{type:"unsigned long",
default:0},codeBase:ee,codeType:String,border:{type:String,treatNullAsEmptyString:!0}}});_({tag:"optgroup",name:"HTMLOptGroupElement",ctor:function(t,r,n){
y.call(this,t,r,n)},attributes:{disabled:Boolean,label:String}});_({tag:"option",name:"HTMLOptionElement",ctor:function(t,r,n){y.call(this,t,
r,n)},props:{form:{get:function(){for(var e=this.parentNode;e&&e.nodeType===Ga.ELEMENT_NODE;){if(e.localName==="select")return e.form;e=e.parentNode}}},
value:{get:function(){return this._getattr("value")||this.text},set:function(e){this._setattr("value",e)}},text:{get:function(){return this.
textContent.replace(/[ \t\n\f\r]+/g," ").trim()},set:function(e){this.textContent=e}}},attributes:{disabled:Boolean,defaultSelected:{name:"s\
elected",type:Boolean},label:String}});_({tag:"output",name:"HTMLOutputElement",ctor:function(t,r,n){Le.call(this,t,r,n)},props:{form:Me.form,
type:{get:function(){return"output"}},defaultValue:{get:function(){return this.textContent},set:function(e){this.textContent=e}},value:{get:function(){
return this.defaultValue},set:function(e){this.defaultValue=e}}},attributes:{htmlFor:{name:"for"},name:String}});_({tag:"p",name:"HTMLParagr\
aphElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{align:String}});_({tag:"param",name:"HTMLParamElement",ctor:function(t,r,n){
y.call(this,t,r,n)},attributes:{name:String,value:String,type:String,valueType:String}});_({tags:["pre","listing","xmp"],name:"HTMLPreElemen\
t",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{width:{type:"long",default:0}}});_({tag:"progress",name:"HTMLProgressElement",ctor:function(t,r,n){
Le.call(this,t,r,n)},props:{form:Me.form},attributes:{value:{type:Number,float:!0,default:0,min:0},max:{type:Number,float:!0,default:1,min:0}}});
_({tags:["q","blockquote"],name:"HTMLQuoteElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{cite:ee}});_({tag:"script",name:"HTM\
LScriptElement",ctor:function(t,r,n){y.call(this,t,r,n)},props:{text:{get:function(){for(var e="",t=0,r=this.childNodes.length;t<r;t++){var n=this.
childNodes[t];n.nodeType===Ga.TEXT_NODE&&(e+=n._data)}return e},set:function(e){this.removeChildren(),e!==null&&e!==""&&this.appendChild(this.
ownerDocument.createTextNode(e))}},nomodule:{get:function(){return this.noModule},set:function(e){this.noModule=e}}},attributes:{src:ee,type:String,
charset:String,referrerPolicy:Wt,fetchPriority:{type:["high","low","auto"],missing:"auto"},defer:Boolean,async:Boolean,noModule:Boolean,crossOrigin:yn,
nonce:String,integrity:String}});_({tag:"select",name:"HTMLSelectElement",ctor:function(t,r,n){Le.call(this,t,r,n)},props:{form:Me.form,options:{
get:function(){return this.getElementsByTagName("option")}}},attributes:{autocomplete:String,name:String,disabled:Boolean,multiple:Boolean,required:Boolean,
size:{type:"unsigned long",default:0}}});_({tag:"span",name:"HTMLSpanElement",ctor:function(t,r,n){y.call(this,t,r,n)}});_({tag:"style",name:"\
HTMLStyleElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{media:String,type:String,scoped:Boolean}});_({tag:"caption",name:"HTM\
LTableCaptionElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{align:String}});_({name:"HTMLTableCellElement",ctor:function(t,r,n){
y.call(this,t,r,n)},attributes:{colSpan:{type:"unsigned long",default:1},rowSpan:{type:"unsigned long",default:1},headers:String,scope:{type:[
"row","col","rowgroup","colgroup"],missing:""},abbr:String,align:String,axis:String,height:String,width:String,ch:{name:"char",type:String},
chOff:{name:"charoff",type:String},noWrap:Boolean,vAlign:String,bgColor:{type:String,treatNullAsEmptyString:!0}}});_({tags:["col","colgroup"],
name:"HTMLTableColElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{span:{type:"limited unsigned long with fallback",default:1,min:1},
align:String,ch:{name:"char",type:String},chOff:{name:"charoff",type:String},vAlign:String,width:String}});_({tag:"table",name:"HTMLTableEle\
ment",ctor:function(t,r,n){y.call(this,t,r,n)},props:{rows:{get:function(){return this.getElementsByTagName("tr")}}},attributes:{align:String,
border:String,frame:String,rules:String,summary:String,width:String,bgColor:{type:String,treatNullAsEmptyString:!0},cellPadding:{type:String,
treatNullAsEmptyString:!0},cellSpacing:{type:String,treatNullAsEmptyString:!0}}});_({tag:"template",name:"HTMLTemplateElement",ctor:function(t,r,n){
y.call(this,t,r,n),this._contentFragment=t._templateDoc.createDocumentFragment(),this._contentFragment._host=this},props:{content:{get:function(){
return this._contentFragment}},serialize:{value:function(){return this.content.serialize()}},cloneNode:{value:function(e){var t=y.prototype.
cloneNode.call(this,e);return e&&(t._contentFragment=this._contentFragment.cloneNode(!0),t._contentFragment._host=t),t}}}});_({tag:"tr",name:"\
HTMLTableRowElement",ctor:function(t,r,n){y.call(this,t,r,n)},props:{cells:{get:function(){return this.querySelectorAll("td,th")}}},attributes:{
align:String,ch:{name:"char",type:String},chOff:{name:"charoff",type:String},vAlign:String,bgColor:{type:String,treatNullAsEmptyString:!0}}});
_({tags:["thead","tfoot","tbody"],name:"HTMLTableSectionElement",ctor:function(t,r,n){y.call(this,t,r,n)},props:{rows:{get:function(){return this.
getElementsByTagName("tr")}}},attributes:{align:String,ch:{name:"char",type:String},chOff:{name:"charoff",type:String},vAlign:String}});_({tag:"\
textarea",name:"HTMLTextAreaElement",ctor:function(t,r,n){Le.call(this,t,r,n)},props:{form:Me.form,type:{get:function(){return"textarea"}},defaultValue:{
get:function(){return this.textContent},set:function(e){this.textContent=e}},value:{get:function(){return this.defaultValue},set:function(e){
this.defaultValue=e}},textLength:{get:function(){return this.value.length}}},attributes:{autocomplete:String,name:String,disabled:Boolean,placeholder:String,
wrap:String,dirName:String,required:Boolean,readOnly:Boolean,rows:{type:"limited unsigned long with fallback",default:2},cols:{type:"limited\
 unsigned long with fallback",default:20},maxLength:{type:"unsigned long",min:0,setmin:0,default:-1},minLength:{type:"unsigned long",min:0,setmin:0,
default:-1}}});_({tag:"time",name:"HTMLTimeElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{dateTime:String,pubDate:Boolean}});
_({tag:"title",name:"HTMLTitleElement",ctor:function(t,r,n){y.call(this,t,r,n)},props:{text:{get:function(){return this.textContent}}}});_({
tag:"ul",name:"HTMLUListElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{type:String,compact:Boolean}});_({name:"HTMLMediaEleme\
nt",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{src:ee,crossOrigin:yn,preload:{type:["metadata","none","auto",{value:"",alias:"auto"}],
missing:"auto"},loop:Boolean,autoplay:Boolean,mediaGroup:String,controls:Boolean,disableRemotePlayback:Boolean,defaultMuted:{name:"muted",type:Boolean}}});
_({name:"HTMLAudioElement",tag:"audio",superclass:Ye.HTMLMediaElement,ctor:function(t,r,n){Ye.HTMLMediaElement.call(this,t,r,n)}});_({name:"\
HTMLVideoElement",tag:"video",superclass:Ye.HTMLMediaElement,ctor:function(t,r,n){Ye.HTMLMediaElement.call(this,t,r,n)},attributes:{poster:ee,
playsInline:Boolean,disablePictureInPicture:Boolean,width:{type:"unsigned long",min:0,default:0},height:{type:"unsigned long",min:0,default:0}}});
_({tag:"td",name:"HTMLTableDataCellElement",superclass:Ye.HTMLTableCellElement,ctor:function(t,r,n){Ye.HTMLTableCellElement.call(this,t,r,n)}});
_({tag:"th",name:"HTMLTableHeaderCellElement",superclass:Ye.HTMLTableCellElement,ctor:function(t,r,n){Ye.HTMLTableCellElement.call(this,t,r,
n)}});_({tag:"frameset",name:"HTMLFrameSetElement",ctor:function(t,r,n){y.call(this,t,r,n)}});_({tag:"frame",name:"HTMLFrameElement",ctor:function(t,r,n){
y.call(this,t,r,n)}});_({tag:"canvas",name:"HTMLCanvasElement",ctor:function(t,r,n){y.call(this,t,r,n)},props:{getContext:{value:_e.nyi},probablySupportsContext:{
value:_e.nyi},setContext:{value:_e.nyi},transferControlToProxy:{value:_e.nyi},toDataURL:{value:_e.nyi},toBlob:{value:_e.nyi}},attributes:{width:{
type:"unsigned long",default:300},height:{type:"unsigned long",default:150}}});_({tag:"dialog",name:"HTMLDialogElement",ctor:function(t,r,n){
y.call(this,t,r,n)},props:{show:{value:_e.nyi},showModal:{value:_e.nyi},close:{value:_e.nyi}},attributes:{open:Boolean,returnValue:String}});
_({tag:"menuitem",name:"HTMLMenuItemElement",ctor:function(t,r,n){y.call(this,t,r,n)},props:{_label:{get:function(){var e=this._getattr("lab\
el");return e!==null&&e!==""?e:(e=this.textContent,e.replace(/[ \t\n\f\r]+/g," ").trim())}},label:{get:function(){var e=this._getattr("label");
return e!==null?e:this._label},set:function(e){this._setattr("label",e)}}},attributes:{type:{type:["command","checkbox","radio"],missing:"co\
mmand"},icon:ee,disabled:Boolean,checked:Boolean,radiogroup:String,default:Boolean}});_({tag:"source",name:"HTMLSourceElement",ctor:function(t,r,n){
y.call(this,t,r,n)},attributes:{srcset:String,sizes:String,media:String,src:ee,type:String,width:String,height:String}});_({tag:"track",name:"\
HTMLTrackElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{src:ee,srclang:String,label:String,default:Boolean,kind:{type:["subti\
tles","captions","descriptions","chapters","metadata"],missing:"subtitles",invalid:"metadata"}},props:{NONE:{get:function(){return 0}},LOADING:{
get:function(){return 1}},LOADED:{get:function(){return 2}},ERROR:{get:function(){return 3}},readyState:{get:_e.nyi},track:{get:_e.nyi}}});_(
{tag:"font",name:"HTMLFontElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{color:{type:String,treatNullAsEmptyString:!0},face:{
type:String},size:{type:String}}});_({tag:"dir",name:"HTMLDirectoryElement",ctor:function(t,r,n){y.call(this,t,r,n)},attributes:{compact:Boolean}});
_({tags:["abbr","address","article","aside","b","bdi","bdo","cite","content","code","dd","dfn","dt","em","figcaption","figure","footer","hea\
der","hgroup","i","kbd","main","mark","nav","noscript","rb","rp","rt","rtc","ruby","s","samp","section","small","strong","sub","summary","su\
p","u","var","wbr","acronym","basefont","big","center","nobr","noembed","noframes","plaintext","strike","tt"]})});var Fa=S((hh,Oo)=>{"use strict";Oo.exports={serializeOne:Cn,serializeChildren:Mf,\u0275escapeMatchingClosingTag:At,\u0275escapeClosingCommentTag:Lo,
\u0275escapeProcessingInstructionContent:Mo};var Ao=ne(),Oe=Ao.NAMESPACE,Nn,wo=Object.assign(Object.create(null),{STYLE:!0,SCRIPT:!0,XMP:!0,
IFRAME:!0,NOEMBED:!0,NOSCRIPT:!0,NOFRAMES:!0,PLAINTEXT:!0}),Ka=Object.assign(Object.create(null),{IFRAME:!0,NOEMBED:!0,NOSCRIPT:!0,NOFRAMES:!0}),
wf=Object.assign(Object.create(null),{TEXTAREA:!0,TITLE:!0}),ko=Object.assign(Object.create(null),{area:!0,base:!0,basefont:!0,bgsound:!0,br:!0,
col:!0,embed:!0,frame:!0,hr:!0,img:!0,input:!0,keygen:!0,link:!0,meta:!0,param:!0,source:!0,track:!0,wbr:!0}),No=/[&<>\u00A0]/g,So=/[&"<>\u00A0]/g;
function An(e){return No.test(e)?e.replace(No,t=>{switch(t){case"&":return"&amp;";case"<":return"&lt;";case">":return"&gt;";case"\xA0":return"\
&nbsp;"}}):e}function Nf(e){return So.test(e)?e.replace(So,t=>{switch(t){case"<":return"&lt;";case">":return"&gt;";case"&":return"&amp;";case'\
"':return"&quot;";case"\xA0":return"&nbsp;"}}):e}function Sf(e){var t=e.namespaceURI;return t?t===Oe.XML?"xml:"+e.localName:t===Oe.XLINK?"xl\
ink:"+e.localName:t===Oe.XMLNS?e.localName==="xmlns"?"xmlns":"xmlns:"+e.localName:e.name:e.localName}function kn(e){var t=e.namespaceURI;return t===
Oe.HTML||t===Oe.SVG||t===Oe.MATHML?e._localName:e.tagName}function Sn(e){let t=[];for(;e;)if(e.nodeType===1){let r=kn(e);r&&(Ka[r.toUpperCase()]||
wf[r.toUpperCase()])&&t.push(r),e=e.parentNode}else e.nodeType===11&&e._host?e=e._host:e=e.parentNode;return t}function za(e){for(var t=null;e;)
if(e.nodeType===1){if(Cf(kn(e)))return!0;t=e,e=e.parentNode}else if(e.nodeType===11&&e._host)e=e._host;else break;return t!==null&&(t.namespaceURI===
Oe.SVG||t.namespaceURI===Oe.MATHML)}function Cf(e){return e.length===3?(e.charCodeAt(0)|32)===115&&(e.charCodeAt(1)|32)===118&&(e.charCodeAt(
2)|32)===103:e.length===4?(e.charCodeAt(0)|32)===109&&(e.charCodeAt(1)|32)===97&&(e.charCodeAt(2)|32)===116&&(e.charCodeAt(3)|32)===104:!1}function At(e,t){
let r=("</"+t).toLowerCase();return e.toLowerCase().includes(r)?e.replace(new RegExp(Af(r),"ig"),n=>"&lt;"+n.slice(1)):e}function Af(e){return e.
replace(/[.*+?^${}()|[\]\\]/g,"\\$&")}function Co(e,t,r){let n=At(e,t);if(r)for(let a of r)n=At(n,a);return n}function kf(e,t,r){let n="",a=0;
for(;a<e.length;){let o=e.indexOf("<!--",a);if(o===-1){n+=An(e.slice(a));break}n+=An(e.slice(a,o));let l=Df(e,o+4);if(l===-1){n+=Co(e.slice(
o),t,r);break}n+=Co(e.slice(o,l),t,r),a=l}return n}function Df(e,t){if(e.charAt(t)===">")return t+1;if(e.charAt(t)==="-"&&e.charAt(t+1)===">")
return t+2;let r=Do.exec(e.slice(t));return r?t+r.index+r[0].length:-1}var Do=/--!?>/;function Lf(e){return e.startsWith(">")?"&gt;"+e.slice(
1):e.startsWith("->")?"-&gt;"+e.slice(2):e}function Lo(e){let t=Lf(e);return Do.test(t)?t.replace(/(--\!?)>/g,"$1&gt;"):t}function Mo(e){return e.
includes(">")?e.replaceAll(">","&gt;"):e}function Mf(e,t){if(e._innerHTML)return e._innerHTML;var r=e.firstChild;if(r===null)return"";Nn===void 0&&
(Nn=_r().elements.HTMLTemplateElement.prototype.serialize);for(var n=[],a="";;){if(r===null){if(n.length===0)return a;var o=n.pop();a=o.output+
Cn(o.kid,o.parent,a),e=o.parent,r=o.kid.nextSibling;continue}var l=r.nodeType===1?r.serialize:void 0;if(r.nodeType===1&&(l===t||l===Nn&&r.content.
serialize===t)){var h=l===Nn?r.content:r;if(!h._innerHTML&&h.firstChild!==null&&!(r.namespaceURI===Oe.HTML&&ko[kn(r)])){n.push({kid:r,parent:e,
output:a}),a="",e=h,r=h.firstChild;continue}a+=Cn(r,e,h._innerHTML||"")}else a+=Cn(r,e);r=r.nextSibling}}function Cn(e,t,r){var n="";switch(e.
nodeType){case 1:var a=e.namespaceURI,o=a===Oe.HTML,l=kn(e);n+="<"+l;for(var h=0,x=e._numattrs;h<x;h++){var g=e._attr(h);n+=" "+Sf(g),g.value!==
void 0&&(n+='="'+Nf(g.value)+'"')}if(n+=">",!(o&&ko[l])){var E=r===void 0?e.serialize():r,T=l.toUpperCase();if(wo[T]&&!Ka[T]&&E.includes("</")){
var N=At(E,l);let M=Sn(t);for(let ve of M)N=At(N,ve);E=N!==E&&za(e)?E.replace(/</g,"&lt;"):N}T==="SCRIPT"&&E.includes("<!--")&&za(e)&&(E=E.replace(
/</g,"&lt;")),n+=E,n+="</"+l+">"}break;case 3:case 4:var u;t.nodeType===1&&t.namespaceURI===Oe.HTML?u=t.tagName:u="",wo[u]?za(t)?n+=An(e.data):
n+=Ka[u]?kf(e.data,t.localName,Sn(t.parentNode)):e.data:n+=An(e.data);break;case 8:let Y=Lo(e.data);if(Y.includes("</")){let M=Sn(t);for(let ve of M)
Y=At(Y,ve)}n+="<!--"+Y+"-->";break;case 7:let I=Mo(e.data);if(I.includes("</")){let M=Sn(t);for(let ve of M)I=At(I,ve)}n+="<?"+e.target+" "+
I+"?>";break;case 10:n+="<!DOCTYPE "+e.name+">";break;default:Ao.InvalidStateError()}return n}});var ue=S((ph,Bo)=>{"use strict";Bo.exports=Z;var Ro=pa(),Dn=ma(),Io=Fa(),X=ne();function Z(){Ro.call(this),this.parentNode=null,this._nextSibling=
this._previousSibling=this,this._index=void 0}var Ee=Z.ELEMENT_NODE=1,Wa=Z.ATTRIBUTE_NODE=2,Ln=Z.TEXT_NODE=3,Of=Z.CDATA_SECTION_NODE=4,If=Z.
ENTITY_REFERENCE_NODE=5,Xa=Z.ENTITY_NODE=6,qo=Z.PROCESSING_INSTRUCTION_NODE=7,Ho=Z.COMMENT_NODE=8,Tr=Z.DOCUMENT_NODE=9,Se=Z.DOCUMENT_TYPE_NODE=
10,dt=Z.DOCUMENT_FRAGMENT_NODE=11,$a=Z.NOTATION_NODE=12,Ya=Z.DOCUMENT_POSITION_DISCONNECTED=1,Qa=Z.DOCUMENT_POSITION_PRECEDING=2,Za=Z.DOCUMENT_POSITION_FOLLOWING=
4,Fo=Z.DOCUMENT_POSITION_CONTAINS=8,Ja=Z.DOCUMENT_POSITION_CONTAINED_BY=16,ei=Z.DOCUMENT_POSITION_IMPLEMENTATION_SPECIFIC=32;Z.prototype=Object.
create(Ro.prototype,{baseURI:{get:X.nyi},parentElement:{get:function(){return this.parentNode&&this.parentNode.nodeType===Ee?this.parentNode:
null}},hasChildNodes:{value:X.shouldOverride},firstChild:{get:X.shouldOverride},lastChild:{get:X.shouldOverride},isConnected:{get:function(){
let e=this;for(;e!=null;){if(e.nodeType===Z.DOCUMENT_NODE)return!0;e=e.parentNode,e!=null&&e.nodeType===Z.DOCUMENT_FRAGMENT_NODE&&(e=e.host)}
return!1}},previousSibling:{get:function(){var e=this.parentNode;return!e||this===e.firstChild?null:this._previousSibling}},nextSibling:{get:function(){
var e=this.parentNode,t=this._nextSibling;return!e||t===e.firstChild?null:t}},textContent:{get:function(){return null},set:function(e){}},innerText:{
get:function(){return null},set:function(e){}},_countChildrenOfType:{value:function(e){for(var t=0,r=this.firstChild;r!==null;r=r.nextSibling)
r.nodeType===e&&t++;return t}},_ensureInsertValid:{value:function(t,r,n){var a=this,o,l;if(!t.nodeType)throw new TypeError("not a node");switch(a.
nodeType){case Tr:case dt:case Ee:break;default:X.HierarchyRequestError()}switch(t.isAncestor(a)&&X.HierarchyRequestError(),(r!==null||!n)&&
r.parentNode!==a&&X.NotFoundError(),t.nodeType){case dt:case Se:case Ee:case Ln:case qo:case Ho:break;default:X.HierarchyRequestError()}if(a.
nodeType===Tr)switch(t.nodeType){case Ln:X.HierarchyRequestError();break;case dt:switch(t._countChildrenOfType(Ln)>0&&X.HierarchyRequestError(),
t._countChildrenOfType(Ee)){case 0:break;case 1:if(r!==null)for(n&&r.nodeType===Se&&X.HierarchyRequestError(),l=r.nextSibling;l!==null;l=l.nextSibling)
l.nodeType===Se&&X.HierarchyRequestError();o=a._countChildrenOfType(Ee),n?o>0&&X.HierarchyRequestError():(o>1||o===1&&r.nodeType!==Ee)&&X.HierarchyRequestError();
break;default:X.HierarchyRequestError()}break;case Ee:if(r!==null)for(n&&r.nodeType===Se&&X.HierarchyRequestError(),l=r.nextSibling;l!==null;l=
l.nextSibling)l.nodeType===Se&&X.HierarchyRequestError();o=a._countChildrenOfType(Ee),n?o>0&&X.HierarchyRequestError():(o>1||o===1&&r.nodeType!==
Ee)&&X.HierarchyRequestError();break;case Se:if(r===null)a._countChildrenOfType(Ee)&&X.HierarchyRequestError();else for(l=a.firstChild;l!==null&&
l!==r;l=l.nextSibling)l.nodeType===Ee&&X.HierarchyRequestError();o=a._countChildrenOfType(Se),n?o>0&&X.HierarchyRequestError():(o>1||o===1&&
r.nodeType!==Se)&&X.HierarchyRequestError();break}else t.nodeType===Se&&X.HierarchyRequestError()}},insertBefore:{value:function(t,r){var n=this;
n._ensureInsertValid(t,r,!0);var a=r;return a===t&&(a=t.nextSibling),n.doc.adoptNode(t),t._insertOrReplace(n,a,!1),t}},appendChild:{value:function(e){
return this.insertBefore(e,null)}},_appendChild:{value:function(e){e._insertOrReplace(this,null,!1)}},removeChild:{value:function(t){var r=this;
if(!t.nodeType)throw new TypeError("not a node");return t.parentNode!==r&&X.NotFoundError(),t.remove(),t}},replaceChild:{value:function(t,r){
var n=this;return n._ensureInsertValid(t,r,!1),t.doc!==n.doc&&n.doc.adoptNode(t),t._insertOrReplace(n,r,!0),r}},contains:{value:function(t){
return t===null?!1:this===t?!0:(this.compareDocumentPosition(t)&Ja)!==0}},compareDocumentPosition:{value:function(t){if(this===t)return 0;if(this.
doc!==t.doc||this.rooted!==t.rooted)return Ya+ei;for(var r=[],n=[],a=this;a!==null;a=a.parentNode)r.push(a);for(a=t;a!==null;a=a.parentNode)
n.push(a);if(r.reverse(),n.reverse(),r[0]!==n[0])return Ya+ei;a=Math.min(r.length,n.length);for(var o=1;o<a;o++)if(r[o]!==n[o])return r[o].index<
n[o].index?Za:Qa;return r.length<n.length?Za+Ja:Qa+Fo}},isSameNode:{value:function(t){return this===t}},isEqualNode:{value:function(t){if(!t||
t.nodeType!==this.nodeType||!this.isEqual(t))return!1;for(var r=this.firstChild,n=t.firstChild;r&&n;r=r.nextSibling,n=n.nextSibling)if(!r.isEqualNode(
n))return!1;return r===null&&n===null}},cloneNode:{value:function(e){var t=this.clone();if(e)for(var r=this.firstChild;r!==null;r=r.nextSibling)
t._appendChild(r.cloneNode(!0));return t}},lookupPrefix:{value:function(t){var r;if(t===""||t===null||t===void 0)return null;switch(this.nodeType){case Ee:
return this._lookupNamespacePrefix(t,this);case Tr:return r=this.documentElement,r?r.lookupPrefix(t):null;case Xa:case $a:case dt:case Se:return null;case Wa:
return r=this.ownerElement,r?r.lookupPrefix(t):null;default:return r=this.parentElement,r?r.lookupPrefix(t):null}}},lookupNamespaceURI:{value:function(t){
(t===""||t===void 0)&&(t=null);var r;switch(this.nodeType){case Ee:return X.shouldOverride();case Tr:return r=this.documentElement,r?r.lookupNamespaceURI(
t):null;case Xa:case $a:case Se:case dt:return null;case Wa:return r=this.ownerElement,r?r.lookupNamespaceURI(t):null;default:return r=this.
parentElement,r?r.lookupNamespaceURI(t):null}}},isDefaultNamespace:{value:function(t){(t===""||t===void 0)&&(t=null);var r=this.lookupNamespaceURI(
null);return r===t}},index:{get:function(){var e=this.parentNode;if(this===e.firstChild)return 0;var t=e.childNodes;if(this._index===void 0||
t[this._index]!==this){for(var r=0;r<t.length;r++)t[r]._index=r;X.assert(t[this._index]===this)}return this._index}},isAncestor:{value:function(e){
if(this.doc!==e.doc||this.rooted!==e.rooted)return!1;for(var t=e;t;t=t.parentNode)if(t===this)return!0;return!1}},ensureSameDoc:{value:function(e){
e.ownerDocument===null?e.ownerDocument=this.doc:e.ownerDocument!==this.doc&&X.WrongDocumentError()}},removeChildren:{value:X.shouldOverride},
_insertOrReplace:{value:function(t,r,n){var a=this,o,l;if(a.nodeType===dt&&a.rooted&&X.HierarchyRequestError(),t._childNodes&&(o=r===null?t.
_childNodes.length:r.index,a.parentNode===t)){var h=a.index;h<o&&o--}n&&(r.rooted&&r.doc.mutateRemove(r),r.parentNode=null);var x=r;x===null&&
(x=t.firstChild);var g=a.rooted&&t.rooted;if(a.nodeType===dt){for(var E=[0,n?1:0],T,N=a.firstChild;N!==null;N=T)T=N.nextSibling,E.push(N),N.
parentNode=t;var u=E.length;if(n?Dn.replace(x,u>2?E[2]:null):u>2&&x!==null&&Dn.insertBefore(E[2],x),t._childNodes)for(E[0]=r===null?t._childNodes.
length:r._index,t._childNodes.splice.apply(t._childNodes,E),l=2;l<u;l++)E[l]._index=E[0]+(l-2);else t._firstChild===r&&(u>2?t._firstChild=E[2]:
n&&(t._firstChild=null));if(a._childNodes?a._childNodes.length=0:a._firstChild=null,t.rooted)for(t.modify(),l=2;l<u;l++)t.doc.mutateInsert(E[l])}else{
if(r===a)return;g?a._remove():a.parentNode&&a.remove(),a.parentNode=t,n?(Dn.replace(x,a),t._childNodes?(a._index=o,t._childNodes[o]=a):t._firstChild===
r&&(t._firstChild=a)):(x!==null&&Dn.insertBefore(a,x),t._childNodes?(a._index=o,t._childNodes.splice(o,0,a)):t._firstChild===r&&(t._firstChild=
a)),g?(t.modify(),t.doc.mutateMove(a)):t.rooted&&(t.modify(),t.doc.mutateInsert(a))}}},lastModTime:{get:function(){return this._lastModTime||
(this._lastModTime=this.doc.modclock),this._lastModTime}},modify:{value:function(){if(this.doc.modclock)for(var e=++this.doc.modclock,t=this;t;t=
t.parentElement)t._lastModTime&&(t._lastModTime=e)}},doc:{get:function(){return this.ownerDocument||this}},rooted:{get:function(){return!!this.
_nid}},normalize:{value:function(){for(var e,t=this.firstChild;t!==null;t=e)if(e=t.nextSibling,t.normalize&&t.normalize(),t.nodeType===Z.TEXT_NODE){
if(t.nodeValue===""){this.removeChild(t);continue}var r=t.previousSibling;r!==null&&r.nodeType===Z.TEXT_NODE&&(r.appendData(t.nodeValue),this.
removeChild(t))}}},serialize:{value:function(){return Io.serializeChildren(this,Z.prototype.serialize)}},outerHTML:{get:function(){return Io.
serializeOne(this,{nodeType:0})},set:X.nyi},ELEMENT_NODE:{value:Ee},ATTRIBUTE_NODE:{value:Wa},TEXT_NODE:{value:Ln},CDATA_SECTION_NODE:{value:Of},
ENTITY_REFERENCE_NODE:{value:If},ENTITY_NODE:{value:Xa},PROCESSING_INSTRUCTION_NODE:{value:qo},COMMENT_NODE:{value:Ho},DOCUMENT_NODE:{value:Tr},
DOCUMENT_TYPE_NODE:{value:Se},DOCUMENT_FRAGMENT_NODE:{value:dt},NOTATION_NODE:{value:$a},DOCUMENT_POSITION_DISCONNECTED:{value:Ya},DOCUMENT_POSITION_PRECEDING:{
value:Qa},DOCUMENT_POSITION_FOLLOWING:{value:Za},DOCUMENT_POSITION_CONTAINS:{value:Fo},DOCUMENT_POSITION_CONTAINED_BY:{value:Ja},DOCUMENT_POSITION_IMPLEMENTATION_SPECIFIC:{
value:ei}})});var ti=S((mh,Go)=>{"use strict";Go.exports=Vo;var Uo=ue(),qf=Ct(),jo=ne(),Po=jo.HierarchyRequestError,Hf=jo.NotFoundError;function Vo(){Uo.call(
this)}Vo.prototype=Object.create(Uo.prototype,{hasChildNodes:{value:function(){return!1}},firstChild:{value:null},lastChild:{value:null},insertBefore:{
value:function(e,t){if(!e.nodeType)throw new TypeError("not a node");Po()}},replaceChild:{value:function(e,t){if(!e.nodeType)throw new TypeError(
"not a node");Po()}},removeChild:{value:function(e){if(!e.nodeType)throw new TypeError("not a node");Hf()}},removeChildren:{value:function(){}},
childNodes:{get:function(){return this._childNodes||(this._childNodes=new qf),this._childNodes}}})});var yr=S((gh,Wo)=>{"use strict";Wo.exports=Mn;var Ko=ti(),zo=ne(),Ff=pn(),Rf=ka();function Mn(){Ko.call(this)}Mn.prototype=Object.create(Ko.
prototype,{substringData:{value:function(t,r){if(arguments.length<2)throw new TypeError("Not enough arguments");return t=t>>>0,r=r>>>0,(t>this.
data.length||t<0||r<0)&&zo.IndexSizeError(),this.data.substring(t,t+r)}},appendData:{value:function(t){if(arguments.length<1)throw new TypeError(
"Not enough arguments");this.data+=String(t)}},insertData:{value:function(t,r){return this.replaceData(t,0,r)}},deleteData:{value:function(t,r){
return this.replaceData(t,r,"")}},replaceData:{value:function(t,r,n){var a=this.data,o=a.length;t=t>>>0,r=r>>>0,n=String(n),(t>o||t<0)&&zo.IndexSizeError(),
t+r>o&&(r=o-t);var l=a.substring(0,t),h=a.substring(t+r);this.data=l+n+h}},isEqual:{value:function(t){return this._data===t._data}},length:{
get:function(){return this.data.length}}});Object.defineProperties(Mn.prototype,Ff);Object.defineProperties(Mn.prototype,Rf)});var ni=S((bh,Qo)=>{"use strict";Qo.exports=ri;var Xo=ne(),$o=ue(),Yo=yr();function ri(e,t){Yo.call(this),this.nodeType=$o.TEXT_NODE,this.ownerDocument=
e,this._data=t,this._index=void 0}var wr={get:function(){return this._data},set:function(e){e==null?e="":e=String(e),e!==this._data&&(this._data=
e,this.rooted&&this.ownerDocument.mutateValue(this),this.parentNode&&this.parentNode._textchangehook&&this.parentNode._textchangehook(this))}};
ri.prototype=Object.create(Yo.prototype,{nodeName:{value:"#text"},nodeValue:wr,textContent:wr,innerText:wr,data:{get:wr.get,set:function(e){
wr.set.call(this,e===null?"":String(e))}},splitText:{value:function(t){(t>this._data.length||t<0)&&Xo.IndexSizeError();var r=this._data.substring(
t),n=this.ownerDocument.createTextNode(r);this.data=this.data.substring(0,t);var a=this.parentNode;return a!==null&&a.insertBefore(n,this.nextSibling),
n}},wholeText:{get:function(){for(var t=this.textContent,r=this.nextSibling;r&&r.nodeType===$o.TEXT_NODE;r=r.nextSibling)t+=r.textContent;return t}},
replaceWholeText:{value:Xo.nyi},clone:{value:function(){return new ri(this.ownerDocument,this._data)}}})});var ii=S((Eh,Jo)=>{"use strict";Jo.exports=ai;var Bf=ue(),Zo=yr();function ai(e,t){Zo.call(this),this.nodeType=Bf.COMMENT_NODE,this.ownerDocument=
e,this._data=t}var Nr={get:function(){return this._data},set:function(e){e==null?e="":e=String(e),this._data=e,this.rooted&&this.ownerDocument.
mutateValue(this)}};ai.prototype=Object.create(Zo.prototype,{nodeName:{value:"#comment"},nodeValue:Nr,textContent:Nr,innerText:Nr,data:{get:Nr.
get,set:function(e){Nr.set.call(this,e===null?"":String(e))}},clone:{value:function(){return new ai(this.ownerDocument,this._data)}}})});var oi=S((vh,r0)=>{"use strict";r0.exports=si;var Pf=ue(),Uf=Ct(),t0=hn(),On=Vt(),jf=dn(),e0=ne();function si(e){t0.call(this),this.nodeType=
Pf.DOCUMENT_FRAGMENT_NODE,this.ownerDocument=e}si.prototype=Object.create(t0.prototype,{nodeName:{value:"#document-fragment"},nodeValue:{get:function(){
return null},set:function(){}},textContent:Object.getOwnPropertyDescriptor(On.prototype,"textContent"),innerText:Object.getOwnPropertyDescriptor(
On.prototype,"innerText"),querySelector:{value:function(e){var t=this.querySelectorAll(e);return t.length?t[0]:null}},querySelectorAll:{value:function(e){
var t=Object.create(this);t.isHTML=!0,t.getElementsByTagName=On.prototype.getElementsByTagName,t.nextElement=Object.getOwnPropertyDescriptor(
On.prototype,"firstElementChild").get;var r=jf(e,t);return r.item?r:new Uf(r)}},clone:{value:function(){return new si(this.ownerDocument)}},
isEqual:{value:function(t){return!0}},innerHTML:{get:function(){return this.serialize()},set:e0.nyi},outerHTML:{get:function(){return this.serialize()},
set:e0.nyi}})});var li=S((_h,a0)=>{"use strict";a0.exports=ci;var Vf=ue(),n0=yr();function ci(e,t,r){n0.call(this),this.nodeType=Vf.PROCESSING_INSTRUCTION_NODE,
this.ownerDocument=e,this._target=t,this._data=r}var Sr={get:function(){return this._data},set:function(e){e==null?e="":e=String(e),this._data=
e,this.rooted&&this.ownerDocument.mutateValue(this)}};ci.prototype=Object.create(n0.prototype,{target:{get:function(){return this._target},set:function(){}},
nodeName:{get:function(){return this.target}},nodeValue:Sr,textContent:Sr,innerText:Sr,data:{get:Sr.get,set:function(e){Sr.set.call(this,e===
null?"":String(e))}},clone:{value:function(){return new ci(this.ownerDocument,this.target,this._data)}},isEqual:{value:function(t){return this.
target===t.target&&this._data===t._data}}})});var Cr=S((Th,i0)=>{"use strict";var ui={FILTER_ACCEPT:1,FILTER_REJECT:2,FILTER_SKIP:3,SHOW_ALL:4294967295,SHOW_ELEMENT:1,SHOW_ATTRIBUTE:2,SHOW_TEXT:4,
SHOW_CDATA_SECTION:8,SHOW_ENTITY_REFERENCE:16,SHOW_ENTITY:32,SHOW_PROCESSING_INSTRUCTION:64,SHOW_COMMENT:128,SHOW_DOCUMENT:256,SHOW_DOCUMENT_TYPE:512,
SHOW_DOCUMENT_FRAGMENT:1024,SHOW_NOTATION:2048};i0.exports=ui.constructor=ui.prototype=ui});var xi=S((wh,o0)=>{"use strict";var yh=o0.exports={nextSkippingChildren:Gf,nextAncestorSibling:fi,next:zf,previous:Kf,deepLastChild:s0};function Gf(e,t){
return e===t?null:e.nextSibling!==null?e.nextSibling:fi(e,t)}function fi(e,t){for(e=e.parentNode;e!==null;e=e.parentNode){if(e===t)return null;
if(e.nextSibling!==null)return e.nextSibling}return null}function zf(e,t){var r;return r=e.firstChild,r!==null?r:e===t?null:(r=e.nextSibling,
r!==null?r:fi(e,t))}function s0(e){for(;e.lastChild;)e=e.lastChild;return e}function Kf(e,t){var r;return r=e.previousSibling,r!==null?s0(r):
(r=e.parentNode,r===t?null:r)}});var h0=S((Nh,d0)=>{"use strict";d0.exports=x0;var Wf=ue(),xe=Cr(),c0=xi(),f0=ne(),di={first:"firstChild",last:"lastChild",next:"firstChild",
previous:"lastChild"},hi={first:"nextSibling",last:"previousSibling",next:"nextSibling",previous:"previousSibling"};function l0(e,t){var r,n,
a,o,l;for(n=e._currentNode[di[t]];n!==null;){if(o=e._internalFilter(n),o===xe.FILTER_ACCEPT)return e._currentNode=n,n;if(o===xe.FILTER_SKIP&&
(r=n[di[t]],r!==null)){n=r;continue}for(;n!==null;){if(l=n[hi[t]],l!==null){n=l;break}if(a=n.parentNode,a===null||a===e.root||a===e._currentNode)
return null;n=a}}return null}function u0(e,t){var r,n,a;if(r=e._currentNode,r===e.root)return null;for(;;){for(a=r[hi[t]];a!==null;){if(r=a,
n=e._internalFilter(r),n===xe.FILTER_ACCEPT)return e._currentNode=r,r;a=r[di[t]],(n===xe.FILTER_REJECT||a===null)&&(a=r[hi[t]])}if(r=r.parentNode,
r===null||r===e.root||e._internalFilter(r)===xe.FILTER_ACCEPT)return null}}function x0(e,t,r){(!e||!e.nodeType)&&f0.NotSupportedError(),this.
_root=e,this._whatToShow=Number(t)||0,this._filter=r||null,this._active=!1,this._currentNode=e}Object.defineProperties(x0.prototype,{root:{get:function(){
return this._root}},whatToShow:{get:function(){return this._whatToShow}},filter:{get:function(){return this._filter}},currentNode:{get:function(){
return this._currentNode},set:function(t){if(!(t instanceof Wf))throw new TypeError("Not a Node");this._currentNode=t}},_internalFilter:{value:function(t){
var r,n;if(this._active&&f0.InvalidStateError(),!(1<<t.nodeType-1&this._whatToShow))return xe.FILTER_SKIP;if(n=this._filter,n===null)r=xe.FILTER_ACCEPT;else{
this._active=!0;try{typeof n=="function"?r=n(t):r=n.acceptNode(t)}finally{this._active=!1}}return+r}},parentNode:{value:function(){for(var t=this.
_currentNode;t!==this.root;){if(t=t.parentNode,t===null)return null;if(this._internalFilter(t)===xe.FILTER_ACCEPT)return this._currentNode=t,
t}return null}},firstChild:{value:function(){return l0(this,"first")}},lastChild:{value:function(){return l0(this,"last")}},previousSibling:{
value:function(){return u0(this,"previous")}},nextSibling:{value:function(){return u0(this,"next")}},previousNode:{value:function(){var t,r,
n,a;for(t=this._currentNode;t!==this._root;){for(n=t.previousSibling;n;n=t.previousSibling)if(t=n,r=this._internalFilter(t),r!==xe.FILTER_REJECT){
for(a=t.lastChild;a&&(t=a,r=this._internalFilter(t),r!==xe.FILTER_REJECT);a=t.lastChild);if(r===xe.FILTER_ACCEPT)return this._currentNode=t,
t}if(t===this.root||t.parentNode===null)return null;if(t=t.parentNode,this._internalFilter(t)===xe.FILTER_ACCEPT)return this._currentNode=t,
t}return null}},nextNode:{value:function(){var t,r,n,a;t=this._currentNode,r=xe.FILTER_ACCEPT;e:for(;;){for(n=t.firstChild;n;n=t.firstChild){
if(t=n,r=this._internalFilter(t),r===xe.FILTER_ACCEPT)return this._currentNode=t,t;if(r===xe.FILTER_REJECT)break}for(a=c0.nextSkippingChildren(
t,this.root);a;a=c0.nextSkippingChildren(t,this.root)){if(t=a,r=this._internalFilter(t),r===xe.FILTER_ACCEPT)return this._currentNode=t,t;if(r===
xe.FILTER_SKIP)continue e}return null}}},toString:{value:function(){return"[object TreeWalker]"}}})});var v0=S((Sh,E0)=>{"use strict";E0.exports=b0;var pi=Cr(),mi=xi(),g0=ne();function Xf(e,t,r){return r?mi.next(e,t):e===t?null:mi.previous(e,
null)}function p0(e,t){for(;t;t=t.parentNode)if(e===t)return!0;return!1}function m0(e,t){var r,n;for(r=e._referenceNode,n=e._pointerBeforeReferenceNode;;){
if(n===t)n=!n;else if(r=Xf(r,e._root,t),r===null)return null;var a=e._internalFilter(r);if(a===pi.FILTER_ACCEPT)break}return e._referenceNode=
r,e._pointerBeforeReferenceNode=n,r}function b0(e,t,r){(!e||!e.nodeType)&&g0.NotSupportedError(),this._root=e,this._referenceNode=e,this._pointerBeforeReferenceNode=
!0,this._whatToShow=Number(t)||0,this._filter=r||null,this._active=!1,e.doc._attachNodeIterator(this)}Object.defineProperties(b0.prototype,{
root:{get:function(){return this._root}},referenceNode:{get:function(){return this._referenceNode}},pointerBeforeReferenceNode:{get:function(){
return this._pointerBeforeReferenceNode}},whatToShow:{get:function(){return this._whatToShow}},filter:{get:function(){return this._filter}},
_internalFilter:{value:function(t){var r,n;if(this._active&&g0.InvalidStateError(),!(1<<t.nodeType-1&this._whatToShow))return pi.FILTER_SKIP;
if(n=this._filter,n===null)r=pi.FILTER_ACCEPT;else{this._active=!0;try{typeof n=="function"?r=n(t):r=n.acceptNode(t)}finally{this._active=!1}}
return+r}},_preremove:{value:function(t){if(!p0(t,this._root)&&p0(t,this._referenceNode)){if(this._pointerBeforeReferenceNode){for(var r=t;r.
lastChild;)r=r.lastChild;if(r=mi.next(r,this.root),r){this._referenceNode=r;return}this._pointerBeforeReferenceNode=!1}if(t.previousSibling===
null)this._referenceNode=t.parentNode;else{this._referenceNode=t.previousSibling;var n;for(n=this._referenceNode.lastChild;n;n=this._referenceNode.
lastChild)this._referenceNode=n}}}},nextNode:{value:function(){return m0(this,!0)}},previousNode:{value:function(){return m0(this,!1)}},detach:{
value:function(){}},toString:{value:function(){return"[object NodeIterator]"}}})});var Ei=S(In=>{"use strict";var _0=Vt(),$f=Va(),Yf=ne(),Qf=_n(),Zf=In.elements={},T0=Object.create(null);In.createElement=function(e,t,r){var n=T0[t]||
bi;return new n(e,t,r)};function gi(e){return $f(e,bi,Zf,T0)}var bi=gi({superclass:_0,name:"SVGElement",ctor:function(t,r,n){_0.call(this,t,
r,Yf.NAMESPACE.SVG,n)},props:{style:{get:function(){return this._style||(this._style=new Qf(this)),this._style}}}});gi({name:"SVGSVGElement",
ctor:function(t,r,n){bi.call(this,t,r,n)},tag:"svg",props:{createSVGRect:{value:function(){return In.createElement(this.ownerDocument,"rect",
null)}}}});gi({tags:["a","altGlyph","altGlyphDef","altGlyphItem","animate","animateColor","animateMotion","animateTransform","circle","clipP\
ath","color-profile","cursor","defs","desc","ellipse","feBlend","feColorMatrix","feComponentTransfer","feComposite","feConvolveMatrix","feDi\
ffuseLighting","feDisplacementMap","feDistantLight","feFlood","feFuncA","feFuncB","feFuncG","feFuncR","feGaussianBlur","feImage","feMerge","\
feMergeNode","feMorphology","feOffset","fePointLight","feSpecularLighting","feSpotLight","feTile","feTurbulence","filter","font","font-face",
"font-face-format","font-face-name","font-face-src","font-face-uri","foreignObject","g","glyph","glyphRef","hkern","image","line","linearGra\
dient","marker","mask","metadata","missing-glyph","mpath","path","pattern","polygon","polyline","radialGradient","rect","script","set","stop",
"style","switch","symbol","text","textPath","title","tref","tspan","use","view","vkern"]})});var w0=S((Ah,y0)=>{"use strict";y0.exports={VALUE:1,ATTR:2,REMOVE_ATTR:3,REMOVE:4,MOVE:5,INSERT:6}});var Hn=S((kh,q0)=>{"use strict";q0.exports=kr;var oe=ue(),Jf=Ct(),O0=hn(),ht=Vt(),ex=ni(),tx=ii(),I0=on(),Ar=I0.Event,rx=oi(),nx=li(),ax=Dr(),
ix=h0(),sx=v0(),N0=Cr(),S0=Tn(),C0=dn(),qn=ln(),vi=_r(),ox=Ei(),z=ne(),Xt=w0(),Yt=z.NAMESPACE,_i=cn().isApiWritable;function kr(e,t){O0.call(
this),this.nodeType=oe.DOCUMENT_NODE,this.isHTML=e,this._address=t||"about:blank",this.readyState="loading",this.implementation=new ax(this),
this.ownerDocument=null,this._contentType=e?"text/html":"application/xml",this.doctype=null,this.documentElement=null,this._templateDocCache=
null,this._nodeIterators=null,this._nid=1,this._nextnid=2,this._nodes=[null,this],this._byId=null,this.modclock=0}var cx={event:"Event",customevent:"\
CustomEvent",uievent:"UIEvent",mouseevent:"MouseEvent",keyboardevent:"KeyboardEvent",keyevent:"KeyboardEvent"},lx={events:"event",htmlevents:"\
event",mouseevents:"mouseevent",mutationevents:"mutationevent",uievents:"uievent",keyevents:"keyboardevent"},$t=function(e,t,r){return{get:function(){
var n=e.call(this);return n?n[t]:r},set:function(n){var a=e.call(this);a&&(a[t]=n)}}};function A0(e,t){var r,n,a;return e===""&&(e=null),qn.
isValidQName(t)||z.InvalidCharacterError(),r=null,n=t,a=t.indexOf(":"),a>=0&&(r=t.substring(0,a),n=t.substring(a+1)),r!==null&&e===null&&z.NamespaceError(),
r==="xml"&&e!==Yt.XML&&z.NamespaceError(),(r==="xmlns"||t==="xmlns")&&e!==Yt.XMLNS&&z.NamespaceError(),e===Yt.XMLNS&&!(r==="xmlns"||t==="xml\
ns")&&z.NamespaceError(),{namespace:e,prefix:r,localName:n}}kr.prototype=Object.create(O0.prototype,{_setMutationHandler:{value:function(e){
this.mutationHandler=e}},_dispatchRendererEvent:{value:function(e,t,r){var n=this._nodes[e];n&&n._dispatchEvent(new Ar(t,r),!0)}},nodeName:{
value:"#document"},nodeValue:{get:function(){return null},set:function(){}},documentURI:{get:function(){return this._address},set:z.nyi},compatMode:{
get:function(){return this._quirks?"BackCompat":"CSS1Compat"}},createTextNode:{value:function(e){return new ex(this,String(e))}},createComment:{
value:function(e){return new tx(this,e)}},createDocumentFragment:{value:function(){return new rx(this)}},createProcessingInstruction:{value:function(e,t){
return(!qn.isValidName(e)||t.indexOf("?>")!==-1)&&z.InvalidCharacterError(),new nx(this,e,t)}},createAttribute:{value:function(e){return e=String(
e),qn.isValidName(e)||z.InvalidCharacterError(),this.isHTML&&(e=z.toASCIILowerCase(e)),new ht._Attr(null,e,null,null,"")}},createAttributeNS:{
value:function(e,t){e=e==null||e===""?null:String(e),t=String(t);var r=A0(e,t);return new ht._Attr(null,r.localName,r.prefix,r.namespace,"")}},
createElement:{value:function(e){return e=String(e),qn.isValidName(e)||z.InvalidCharacterError(),this.isHTML?(/[A-Z]/.test(e)&&(e=z.toASCIILowerCase(
e)),vi.createElement(this,e,null)):this.contentType==="application/xhtml+xml"?vi.createElement(this,e,null):new ht(this,e,null,null)},writable:_i},
createElementNS:{value:function(e,t){e=e==null||e===""?null:String(e),t=String(t);var r=A0(e,t);return this._createElementNS(r.localName,r.namespace,
r.prefix)},writable:_i},_createElementNS:{value:function(e,t,r){return t===Yt.HTML?vi.createElement(this,e,r):t===Yt.SVG?ox.createElement(this,
e,r):new ht(this,e,t,r)}},createEvent:{value:function(t){t=t.toLowerCase();var r=lx[t]||t,n=I0[cx[r]];if(n){var a=new n("");if(!("_initializ\
ed"in a)){var o=a.initEvent;Object.defineProperty(a,"initEvent",{value:function(h,x,g){this._initialized=!0,!this._dispatching&&(this._propagationStopped=
!1,this._immediatePropagationStopped=!1,o&&o.call(this,h,x,g))},configurable:!0,writable:!0}),r==="customevent"&&typeof a.initCustomEvent!="\
function"&&Object.defineProperty(a,"initCustomEvent",{value:function(h,x,g,E){this.initEvent(h,x,g),Object.defineProperty(this,"detail",{value:E,
configurable:!0,enumerable:!0,writable:!0})},configurable:!0,writable:!0})}return a._initialized=!1,a}else z.NotSupportedError()}},createTreeWalker:{
value:function(e,t,r){if(!e)throw new TypeError("root argument is required");if(!(e instanceof oe))throw new TypeError("root not a node");return t=
t===void 0?N0.SHOW_ALL:+t,r=r===void 0?null:r,new ix(e,t,r)}},createNodeIterator:{value:function(e,t,r){if(!e)throw new TypeError("root argu\
ment is required");if(!(e instanceof oe))throw new TypeError("root not a node");return t=t===void 0?N0.SHOW_ALL:+t,r=r===void 0?null:r,new sx(
e,t,r)}},_attachNodeIterator:{value:function(e){this._nodeIterators||(this._nodeIterators=[]),this._nodeIterators.push(e)}},_detachNodeIterator:{
value:function(e){var t=this._nodeIterators.indexOf(e);this._nodeIterators.splice(t,1)}},_preremoveNodeIterators:{value:function(e){this._nodeIterators&&
this._nodeIterators.forEach(function(t){t._preremove(e)})}},_updateDocTypeElement:{value:function(){this.doctype=this.documentElement=null;for(var t=this.
firstChild;t!==null;t=t.nextSibling)t.nodeType===oe.DOCUMENT_TYPE_NODE?this.doctype=t:t.nodeType===oe.ELEMENT_NODE&&(this.documentElement=t)}},
insertBefore:{value:function(t,r){return oe.prototype.insertBefore.call(this,t,r),this._updateDocTypeElement(),t}},replaceChild:{value:function(t,r){
return oe.prototype.replaceChild.call(this,t,r),this._updateDocTypeElement(),r}},removeChild:{value:function(t){return oe.prototype.removeChild.
call(this,t),this._updateDocTypeElement(),t}},getElementById:{value:function(e){e=String(e);var t=this._idIndex().get(e);return t?t instanceof
Qe?t.getFirst():t:null}},_hasMultipleElementsWithId:{value:function(e){return this._idIndex().get(e)instanceof Qe}},_idIndex:{value:function(){
var t=this._byId;if(t!==null)return t;t=this._byId=new Map;for(var r=this._nodes,n=1,a=this._nextnid;n<a;n++){var o=r[n];if(o!==void 0&&o.nodeType===
oe.ELEMENT_NODE){var l=o.getAttributeNS(null,"id");l&&this.addId(l,o)}}return t}},getElementsByName:{value:ht.prototype.getElementsByName},getElementsByTagName:{
value:ht.prototype.getElementsByTagName},getElementsByTagNameNS:{value:ht.prototype.getElementsByTagNameNS},getElementsByClassName:{value:ht.
prototype.getElementsByClassName},adoptNode:{value:function(t){return t.nodeType===oe.DOCUMENT_NODE&&z.NotSupportedError(),t.nodeType===oe.ATTRIBUTE_NODE||
(t.parentNode&&t.parentNode.removeChild(t),t.ownerDocument!==this&&dx(t,this)),t}},importNode:{value:function(t,r){return this.adoptNode(t.cloneNode(
r))},writable:_i},origin:{get:function(){return null}},characterSet:{get:function(){return"UTF-8"}},contentType:{get:function(){return this.
_contentType}},URL:{get:function(){return this._address}},domain:{get:z.nyi,set:z.nyi},referrer:{get:z.nyi},cookie:{get:z.nyi,set:z.nyi},lastModified:{
get:z.nyi},location:{get:function(){return this.defaultView?this.defaultView.location:null},set:z.nyi},_titleElement:{get:function(){return this.
getElementsByTagName("title").item(0)||null}},title:{get:function(){var e=this._titleElement,t=e?e.textContent:"";return t.replace(/[ \t\n\r\f]+/g,
" ").replace(/(^ )|( $)/g,"")},set:function(e){var t=this._titleElement,r=this.head;!t&&!r||(t||(t=this.createElement("title"),r.appendChild(
t)),t.textContent=e)}},dir:$t(function(){var e=this.documentElement;if(e&&e.tagName==="HTML")return e},"dir",""),fgColor:$t(function(){return this.
body},"text",""),linkColor:$t(function(){return this.body},"link",""),vlinkColor:$t(function(){return this.body},"vLink",""),alinkColor:$t(function(){
return this.body},"aLink",""),bgColor:$t(function(){return this.body},"bgColor",""),charset:{get:function(){return this.characterSet}},inputEncoding:{
get:function(){return this.characterSet}},scrollingElement:{get:function(){return this._quirks?this.body:this.documentElement}},body:{get:function(){
return k0(this.documentElement,"body")},set:z.nyi},head:{get:function(){return k0(this.documentElement,"head")}},images:{get:z.nyi},embeds:{
get:z.nyi},plugins:{get:z.nyi},links:{get:z.nyi},forms:{get:z.nyi},scripts:{get:z.nyi},applets:{get:function(){return[]}},activeElement:{get:function(){
return null}},innerHTML:{get:function(){return this.serialize()},set:z.nyi},outerHTML:{get:function(){return this.serialize()},set:z.nyi},write:{
value:function(e){if(this.isHTML||z.InvalidStateError(),!!this._parser){this._parser;var t=arguments.join("");this._parser.parse(t)}}},writeln:{
value:function(t){this.write(Array.prototype.join.call(arguments,"")+`
`)}},open:{value:function(){this.documentElement=null}},close:{value:function(){this.readyState="interactive",this._dispatchEvent(new Ar("re\
adystatechange"),!0),this._dispatchEvent(new Ar("DOMContentLoaded"),!0),this.readyState="complete",this._dispatchEvent(new Ar("readystatecha\
nge"),!0),this.defaultView&&this.defaultView._dispatchEvent(new Ar("load"),!0)}},clone:{value:function(){var t=new kr(this.isHTML,this._address);
return t._quirks=this._quirks,t._contentType=this._contentType,t}},cloneNode:{value:function(t){var r=oe.prototype.cloneNode.call(this,!1);if(t)
for(var n=this.firstChild;n!==null;n=n.nextSibling)r._appendChild(r.importNode(n,!0));return r._updateDocTypeElement(),r}},isEqual:{value:function(t){
return!0}},mutateValue:{value:function(e){this.mutationHandler&&this.mutationHandler({type:Xt.VALUE,target:e,data:e.data})}},mutateAttr:{value:function(e,t){
this.mutationHandler&&this.mutationHandler({type:Xt.ATTR,target:e.ownerElement,attr:e})}},mutateRemoveAttr:{value:function(e){this.mutationHandler&&
this.mutationHandler({type:Xt.REMOVE_ATTR,target:e.ownerElement,attr:e})}},mutateRemove:{value:function(e){this.mutationHandler&&this.mutationHandler(
{type:Xt.REMOVE,target:e.parentNode,node:e}),xx(e)}},mutateInsert:{value:function(e){fx(e),this.mutationHandler&&this.mutationHandler({type:Xt.
INSERT,target:e.parentNode,node:e})}},mutateMove:{value:function(e){this.mutationHandler&&this.mutationHandler({type:Xt.MOVE,target:e})}},addId:{
value:function(t,r){var n=this._byId;if(n!==null){var a=n.get(t);a?(a instanceof Qe||(a=new Qe(a),n.set(t,a)),a.add(r)):n.set(t,r)}}},delId:{
value:function(t,r){var n=this._byId;if(n!==null){var a=n.get(t);z.assert(a),a instanceof Qe?(a.del(r),a.length===1&&n.set(t,a.downgrade())):
n.delete(t)}}},_resolve:{value:function(e){return new S0(this._documentBaseURL).resolve(e)}},_documentBaseURL:{get:function(){var e=this._address;
e==="about:blank"&&(e="/");var t=this.querySelector("base[href]");return t?new S0(e).resolve(t.getAttribute("href")):e}},_templateDoc:{get:function(){
if(!this._templateDocCache){var e=new kr(this.isHTML,this._address);this._templateDocCache=e._templateDocCache=e}return this._templateDocCache}},
querySelector:{value:function(e){return C0(e,this)[0]??null}},querySelectorAll:{value:function(e){var t=C0(e,this);return t.item?t:new Jf(t)}}});
var ux=["abort","canplay","canplaythrough","change","click","contextmenu","cuechange","dblclick","drag","dragend","dragenter","dragleave","d\
ragover","dragstart","drop","durationchange","emptied","ended","input","invalid","keydown","keypress","keyup","loadeddata","loadedmetadata",
"loadstart","mousedown","mousemove","mouseout","mouseover","mouseup","mousewheel","pause","play","playing","progress","ratechange","readysta\
techange","reset","seeked","seeking","select","show","stalled","submit","suspend","timeupdate","volumechange","waiting","blur","error","focu\
s","load","scroll"];ux.forEach(function(e){Object.defineProperty(kr.prototype,"on"+e,{get:function(){return this._getEventHandler(e)},set:function(t){
this._setEventHandler(e,t)}})});function k0(e,t){if(e&&e.isHTML){for(var r=e.firstChild;r!==null;r=r.nextSibling)if(r.nodeType===oe.ELEMENT_NODE&&
r.localName===t&&r.namespaceURI===Yt.HTML)return r}return null}function D0(e){if(e._nid=e.ownerDocument._nextnid++,e.ownerDocument._nodes[e.
_nid]=e,e.nodeType===oe.ELEMENT_NODE){if(e.ownerDocument._byId!==null){var t=e.getAttributeNS(null,"id");t&&e.ownerDocument.addId(t,e)}e._roothook&&
e._roothook()}}function L0(e){if(e.nodeType===oe.ELEMENT_NODE&&e.ownerDocument._byId!==null){var t=e.getAttributeNS(null,"id");t&&e.ownerDocument.
delId(t,e)}e.ownerDocument._nodes[e._nid]=void 0,e._nid=void 0}function fx(e){D0(e),e.nodeType===oe.ELEMENT_NODE&&e.firstChild!==null&&Ti(e.
firstChild,D0,void 0,!0)}function xx(e){L0(e),e.firstChild!==null&&Ti(e.firstChild,L0,void 0,!1)}function dx(e,t){M0(e,t),e.firstChild!==null&&
Ti(e.firstChild,M0,t,!1)}function M0(e,t){e.ownerDocument=t,e._lastModTime=void 0,e._tagName!==void 0&&(e._tagName=void 0)}function Ti(e,t,r,n){
for(var a=null;;){if(t(e,r),(!n||e.nodeType===oe.ELEMENT_NODE)&&e.firstChild!==null){a===null&&(a=[]),a.push(e),e=e.firstChild;continue}for(;e.
nextSibling===null;){if(a===null||a.length===0)return;e=a.pop()}e=e.nextSibling}}function Qe(e){this.nodes=new Map,this.nodes.set(e._nid,e),
this.length=1,this.firstNode=void 0}Qe.prototype.add=function(e){this.nodes.has(e._nid)||(this.nodes.set(e._nid,e),this.length++,this.firstNode=
void 0)};Qe.prototype.del=function(e){this.nodes.delete(e._nid)&&(this.length--,this.firstNode=void 0)};Qe.prototype.getFirst=function(){if(!this.
firstNode){var e=this;this.nodes.forEach(function(t){(e.firstNode===void 0||e.firstNode.compareDocumentPosition(t)&oe.DOCUMENT_POSITION_PRECEDING)&&
(e.firstNode=t)})}return this.firstNode};Qe.prototype.downgrade=function(){return this.length===1?this.nodes.values().next().value:this}});var Rn=S((Dh,F0)=>{"use strict";F0.exports=Fn;var hx=ue(),H0=ti(),px=pn();function Fn(e,t,r,n){H0.call(this),this.nodeType=hx.DOCUMENT_TYPE_NODE,
this.ownerDocument=e||null,this._name=t,this.publicId=r||"",this.systemId=n||""}Fn.prototype=Object.create(H0.prototype,{name:{get:function(){
return this._name},set:function(){}},nodeName:{get:function(){return this.name}},nodeValue:{get:function(){return null},set:function(){}},clone:{
value:function(){return new Fn(this.ownerDocument,this.name,this.publicId,this.systemId)}},isEqual:{value:function(t){return this.name===t.name&&
this.publicId===t.publicId&&this.systemId===t.systemId}}});Object.defineProperties(Fn.prototype,px)});var zn=S((Lh,sc)=>{"use strict";sc.exports=U;var mx=Hn(),gx=Rn(),yi=ue(),C=ne().NAMESPACE,Z0=_r(),$=Z0.elements,kt=Function.prototype.apply.
bind(Array.prototype.push),Bn=-1,Qt=1,he=2,R=3,Be=4,bx=5,Ex=[],vx=/^HTML$|^-\/\/W3O\/\/DTD W3 HTML Strict 3\.0\/\/EN\/\/$|^-\/W3C\/DTD HTML 4\.0 Transitional\/EN$|^\+\/\/Silmaril\/\/dtd html Pro v0r11 19970101\/\/|^-\/\/AdvaSoft Ltd\/\/DTD HTML 3\.0 asWedit \+ extensions\/\/|^-\/\/AS\/\/DTD HTML 3\.0 asWedit \+ extensions\/\/|^-\/\/IETF\/\/DTD HTML 2\.0 Level 1\/\/|^-\/\/IETF\/\/DTD HTML 2\.0 Level 2\/\/|^-\/\/IETF\/\/DTD HTML 2\.0 Strict Level 1\/\/|^-\/\/IETF\/\/DTD HTML 2\.0 Strict Level 2\/\/|^-\/\/IETF\/\/DTD HTML 2\.0 Strict\/\/|^-\/\/IETF\/\/DTD HTML 2\.0\/\/|^-\/\/IETF\/\/DTD HTML 2\.1E\/\/|^-\/\/IETF\/\/DTD HTML 3\.0\/\/|^-\/\/IETF\/\/DTD HTML 3\.2 Final\/\/|^-\/\/IETF\/\/DTD HTML 3\.2\/\/|^-\/\/IETF\/\/DTD HTML 3\/\/|^-\/\/IETF\/\/DTD HTML Level 0\/\/|^-\/\/IETF\/\/DTD HTML Level 1\/\/|^-\/\/IETF\/\/DTD HTML Level 2\/\/|^-\/\/IETF\/\/DTD HTML Level 3\/\/|^-\/\/IETF\/\/DTD HTML Strict Level 0\/\/|^-\/\/IETF\/\/DTD HTML Strict Level 1\/\/|^-\/\/IETF\/\/DTD HTML Strict Level 2\/\/|^-\/\/IETF\/\/DTD HTML Strict Level 3\/\/|^-\/\/IETF\/\/DTD HTML Strict\/\/|^-\/\/IETF\/\/DTD HTML\/\/|^-\/\/Metrius\/\/DTD Metrius Presentational\/\/|^-\/\/Microsoft\/\/DTD Internet Explorer 2\.0 HTML Strict\/\/|^-\/\/Microsoft\/\/DTD Internet Explorer 2\.0 HTML\/\/|^-\/\/Microsoft\/\/DTD Internet Explorer 2\.0 Tables\/\/|^-\/\/Microsoft\/\/DTD Internet Explorer 3\.0 HTML Strict\/\/|^-\/\/Microsoft\/\/DTD Internet Explorer 3\.0 HTML\/\/|^-\/\/Microsoft\/\/DTD Internet Explorer 3\.0 Tables\/\/|^-\/\/Netscape Comm\. Corp\.\/\/DTD HTML\/\/|^-\/\/Netscape Comm\. Corp\.\/\/DTD Strict HTML\/\/|^-\/\/O'Reilly and Associates\/\/DTD HTML 2\.0\/\/|^-\/\/O'Reilly and Associates\/\/DTD HTML Extended 1\.0\/\/|^-\/\/O'Reilly and Associates\/\/DTD HTML Extended Relaxed 1\.0\/\/|^-\/\/SoftQuad Software\/\/DTD HoTMetaL PRO 6\.0::19990601::extensions to HTML 4\.0\/\/|^-\/\/SoftQuad\/\/DTD HoTMetaL PRO 4\.0::19971010::extensions to HTML 4\.0\/\/|^-\/\/Spyglass\/\/DTD HTML 2\.0 Extended\/\/|^-\/\/SQ\/\/DTD HTML 2\.0 HoTMetaL \+ extensions\/\/|^-\/\/Sun Microsystems Corp\.\/\/DTD HotJava HTML\/\/|^-\/\/Sun Microsystems Corp\.\/\/DTD HotJava Strict HTML\/\/|^-\/\/W3C\/\/DTD HTML 3 1995-03-24\/\/|^-\/\/W3C\/\/DTD HTML 3\.2 Draft\/\/|^-\/\/W3C\/\/DTD HTML 3\.2 Final\/\/|^-\/\/W3C\/\/DTD HTML 3\.2\/\/|^-\/\/W3C\/\/DTD HTML 3\.2S Draft\/\/|^-\/\/W3C\/\/DTD HTML 4\.0 Frameset\/\/|^-\/\/W3C\/\/DTD HTML 4\.0 Transitional\/\/|^-\/\/W3C\/\/DTD HTML Experimental 19960712\/\/|^-\/\/W3C\/\/DTD HTML Experimental 970421\/\/|^-\/\/W3C\/\/DTD W3 HTML\/\/|^-\/\/W3O\/\/DTD W3 HTML 3\.0\/\/|^-\/\/WebTechs\/\/DTD Mozilla HTML 2\.0\/\/|^-\/\/WebTechs\/\/DTD Mozilla HTML\/\//i,
_x="http://www.ibm.com/data/dtd/v11/ibmxhtml1-transitional.dtd",R0=/^-\/\/W3C\/\/DTD HTML 4\.01 Frameset\/\/|^-\/\/W3C\/\/DTD HTML 4\.01 Transitional\/\//i,
Tx=/^-\/\/W3C\/\/DTD XHTML 1\.0 Frameset\/\/|^-\/\/W3C\/\/DTD XHTML 1\.0 Transitional\/\//i,Lt=Object.create(null);Lt[C.HTML]={__proto__:null,
address:!0,applet:!0,area:!0,article:!0,aside:!0,base:!0,basefont:!0,bgsound:!0,blockquote:!0,body:!0,br:!0,button:!0,caption:!0,center:!0,col:!0,
colgroup:!0,dd:!0,details:!0,dir:!0,div:!0,dl:!0,dt:!0,embed:!0,fieldset:!0,figcaption:!0,figure:!0,footer:!0,form:!0,frame:!0,frameset:!0,h1:!0,
h2:!0,h3:!0,h4:!0,h5:!0,h6:!0,head:!0,header:!0,hgroup:!0,hr:!0,html:!0,iframe:!0,img:!0,input:!0,li:!0,link:!0,listing:!0,main:!0,marquee:!0,
menu:!0,meta:!0,nav:!0,noembed:!0,noframes:!0,noscript:!0,object:!0,ol:!0,p:!0,param:!0,plaintext:!0,pre:!0,script:!0,section:!0,select:!0,source:!0,
style:!0,summary:!0,table:!0,tbody:!0,td:!0,template:!0,textarea:!0,tfoot:!0,th:!0,thead:!0,title:!0,tr:!0,track:!0,ul:!0,wbr:!0,xmp:!0};Lt[C.
SVG]={__proto__:null,foreignObject:!0,desc:!0,title:!0};Lt[C.MATHML]={__proto__:null,mi:!0,mo:!0,mn:!0,ms:!0,mtext:!0,"annotation-xml":!0};var Si=Object.
create(null);Si[C.HTML]={__proto__:null,address:!0,div:!0,p:!0};var J0=Object.create(null);J0[C.HTML]={__proto__:null,dd:!0,dt:!0};var Zt=Object.
create(null);Zt[C.HTML]={__proto__:null,table:!0,thead:!0,tbody:!0,tfoot:!0,tr:!0};var ec=Object.create(null);ec[C.HTML]={__proto__:null,dd:!0,
dt:!0,li:!0,menuitem:!0,optgroup:!0,option:!0,p:!0,rb:!0,rp:!0,rt:!0,rtc:!0};var tc=Object.create(null);tc[C.HTML]={__proto__:null,caption:!0,
colgroup:!0,dd:!0,dt:!0,li:!0,optgroup:!0,option:!0,p:!0,rb:!0,rp:!0,rt:!0,rtc:!0,tbody:!0,td:!0,tfoot:!0,th:!0,thead:!0,tr:!0};var jn=Object.
create(null);jn[C.HTML]={__proto__:null,table:!0,template:!0,html:!0};var Vn=Object.create(null);Vn[C.HTML]={__proto__:null,tbody:!0,tfoot:!0,
thead:!0,template:!0,html:!0};var Ci=Object.create(null);Ci[C.HTML]={__proto__:null,tr:!0,template:!0,html:!0};var rc=Object.create(null);rc[C.
HTML]={__proto__:null,button:!0,fieldset:!0,input:!0,keygen:!0,object:!0,output:!0,select:!0,textarea:!0,img:!0};var Pe=Object.create(null);
Pe[C.HTML]={__proto__:null,applet:!0,caption:!0,html:!0,table:!0,td:!0,th:!0,marquee:!0,object:!0,template:!0};Pe[C.MATHML]={__proto__:null,
mi:!0,mo:!0,mn:!0,ms:!0,mtext:!0,"annotation-xml":!0};Pe[C.SVG]={__proto__:null,foreignObject:!0,desc:!0,title:!0};var Gn=Object.create(Pe);
Gn[C.HTML]=Object.create(Pe[C.HTML]);Gn[C.HTML].ol=!0;Gn[C.HTML].ul=!0;var Lr=Object.create(Pe);Lr[C.HTML]=Object.create(Pe[C.HTML]);Lr[C.HTML].
button=!0;var nc=Object.create(null);nc[C.HTML]={__proto__:null,html:!0,table:!0,template:!0};var yx=Object.create(null);yx[C.HTML]={__proto__:null,
optgroup:!0,option:!0};var ac=Object.create(null);ac[C.MATHML]={__proto__:null,mi:!0,mo:!0,mn:!0,ms:!0,mtext:!0};var ic=Object.create(null);
ic[C.SVG]={__proto__:null,foreignObject:!0,desc:!0,title:!0};var B0={__proto__:null,"xlink:actuate":C.XLINK,"xlink:arcrole":C.XLINK,"xlink:h\
ref":C.XLINK,"xlink:role":C.XLINK,"xlink:show":C.XLINK,"xlink:title":C.XLINK,"xlink:type":C.XLINK,"xml:base":C.XML,"xml:lang":C.XML,"xml:spa\
ce":C.XML,xmlns:C.XMLNS,"xmlns:xlink":C.XMLNS},P0={__proto__:null,attributename:"attributeName",attributetype:"attributeType",basefrequency:"\
baseFrequency",baseprofile:"baseProfile",calcmode:"calcMode",clippathunits:"clipPathUnits",diffuseconstant:"diffuseConstant",edgemode:"edgeM\
ode",filterunits:"filterUnits",glyphref:"glyphRef",gradienttransform:"gradientTransform",gradientunits:"gradientUnits",kernelmatrix:"kernelM\
atrix",kernelunitlength:"kernelUnitLength",keypoints:"keyPoints",keysplines:"keySplines",keytimes:"keyTimes",lengthadjust:"lengthAdjust",limitingconeangle:"\
limitingConeAngle",markerheight:"markerHeight",markerunits:"markerUnits",markerwidth:"markerWidth",maskcontentunits:"maskContentUnits",maskunits:"\
maskUnits",numoctaves:"numOctaves",pathlength:"pathLength",patterncontentunits:"patternContentUnits",patterntransform:"patternTransform",patternunits:"\
patternUnits",pointsatx:"pointsAtX",pointsaty:"pointsAtY",pointsatz:"pointsAtZ",preservealpha:"preserveAlpha",preserveaspectratio:"preserveA\
spectRatio",primitiveunits:"primitiveUnits",refx:"refX",refy:"refY",repeatcount:"repeatCount",repeatdur:"repeatDur",requiredextensions:"requ\
iredExtensions",requiredfeatures:"requiredFeatures",specularconstant:"specularConstant",specularexponent:"specularExponent",spreadmethod:"sp\
readMethod",startoffset:"startOffset",stddeviation:"stdDeviation",stitchtiles:"stitchTiles",surfacescale:"surfaceScale",systemlanguage:"syst\
emLanguage",tablevalues:"tableValues",targetx:"targetX",targety:"targetY",textlength:"textLength",viewbox:"viewBox",viewtarget:"viewTarget",
xchannelselector:"xChannelSelector",ychannelselector:"yChannelSelector",zoomandpan:"zoomAndPan"},U0={__proto__:null,altglyph:"altGlyph",altglyphdef:"\
altGlyphDef",altglyphitem:"altGlyphItem",animatecolor:"animateColor",animatemotion:"animateMotion",animatetransform:"animateTransform",clippath:"\
clipPath",feblend:"feBlend",fecolormatrix:"feColorMatrix",fecomponenttransfer:"feComponentTransfer",fecomposite:"feComposite",feconvolvematrix:"\
feConvolveMatrix",fediffuselighting:"feDiffuseLighting",fedisplacementmap:"feDisplacementMap",fedistantlight:"feDistantLight",feflood:"feFlo\
od",fefunca:"feFuncA",fefuncb:"feFuncB",fefuncg:"feFuncG",fefuncr:"feFuncR",fegaussianblur:"feGaussianBlur",feimage:"feImage",femerge:"feMer\
ge",femergenode:"feMergeNode",femorphology:"feMorphology",feoffset:"feOffset",fepointlight:"fePointLight",fespecularlighting:"feSpecularLigh\
ting",fespotlight:"feSpotLight",fetile:"feTile",feturbulence:"feTurbulence",foreignobject:"foreignObject",glyphref:"glyphRef",lineargradient:"\
linearGradient",radialgradient:"radialGradient",textpath:"textPath"},j0={__proto__:null,0:65533,128:8364,130:8218,131:402,132:8222,133:8230,
134:8224,135:8225,136:710,137:8240,138:352,139:8249,140:338,142:381,145:8216,146:8217,147:8220,148:8221,149:8226,150:8211,151:8212,152:732,153:8482,
154:353,155:8250,156:339,158:382,159:376},wx={__proto__:null,AElig:198,"AElig;":198,AMP:38,"AMP;":38,Aacute:193,"Aacute;":193,"Abreve;":258,
Acirc:194,"Acirc;":194,"Acy;":1040,"Afr;":[55349,56580],Agrave:192,"Agrave;":192,"Alpha;":913,"Amacr;":256,"And;":10835,"Aogon;":260,"Aopf;":[
55349,56632],"ApplyFunction;":8289,Aring:197,"Aring;":197,"Ascr;":[55349,56476],"Assign;":8788,Atilde:195,"Atilde;":195,Auml:196,"Auml;":196,
"Backslash;":8726,"Barv;":10983,"Barwed;":8966,"Bcy;":1041,"Because;":8757,"Bernoullis;":8492,"Beta;":914,"Bfr;":[55349,56581],"Bopf;":[55349,
56633],"Breve;":728,"Bscr;":8492,"Bumpeq;":8782,"CHcy;":1063,COPY:169,"COPY;":169,"Cacute;":262,"Cap;":8914,"CapitalDifferentialD;":8517,"Ca\
yleys;":8493,"Ccaron;":268,Ccedil:199,"Ccedil;":199,"Ccirc;":264,"Cconint;":8752,"Cdot;":266,"Cedilla;":184,"CenterDot;":183,"Cfr;":8493,"Ch\
i;":935,"CircleDot;":8857,"CircleMinus;":8854,"CirclePlus;":8853,"CircleTimes;":8855,"ClockwiseContourIntegral;":8754,"CloseCurlyDoubleQuote\
;":8221,"CloseCurlyQuote;":8217,"Colon;":8759,"Colone;":10868,"Congruent;":8801,"Conint;":8751,"ContourIntegral;":8750,"Copf;":8450,"Coprodu\
ct;":8720,"CounterClockwiseContourIntegral;":8755,"Cross;":10799,"Cscr;":[55349,56478],"Cup;":8915,"CupCap;":8781,"DD;":8517,"DDotrahd;":10513,
"DJcy;":1026,"DScy;":1029,"DZcy;":1039,"Dagger;":8225,"Darr;":8609,"Dashv;":10980,"Dcaron;":270,"Dcy;":1044,"Del;":8711,"Delta;":916,"Dfr;":[
55349,56583],"DiacriticalAcute;":180,"DiacriticalDot;":729,"DiacriticalDoubleAcute;":733,"DiacriticalGrave;":96,"DiacriticalTilde;":732,"Dia\
mond;":8900,"DifferentialD;":8518,"Dopf;":[55349,56635],"Dot;":168,"DotDot;":8412,"DotEqual;":8784,"DoubleContourIntegral;":8751,"DoubleDot;":168,
"DoubleDownArrow;":8659,"DoubleLeftArrow;":8656,"DoubleLeftRightArrow;":8660,"DoubleLeftTee;":10980,"DoubleLongLeftArrow;":10232,"DoubleLong\
LeftRightArrow;":10234,"DoubleLongRightArrow;":10233,"DoubleRightArrow;":8658,"DoubleRightTee;":8872,"DoubleUpArrow;":8657,"DoubleUpDownArro\
w;":8661,"DoubleVerticalBar;":8741,"DownArrow;":8595,"DownArrowBar;":10515,"DownArrowUpArrow;":8693,"DownBreve;":785,"DownLeftRightVector;":10576,
"DownLeftTeeVector;":10590,"DownLeftVector;":8637,"DownLeftVectorBar;":10582,"DownRightTeeVector;":10591,"DownRightVector;":8641,"DownRightV\
ectorBar;":10583,"DownTee;":8868,"DownTeeArrow;":8615,"Downarrow;":8659,"Dscr;":[55349,56479],"Dstrok;":272,"ENG;":330,ETH:208,"ETH;":208,Eacute:201,
"Eacute;":201,"Ecaron;":282,Ecirc:202,"Ecirc;":202,"Ecy;":1069,"Edot;":278,"Efr;":[55349,56584],Egrave:200,"Egrave;":200,"Element;":8712,"Em\
acr;":274,"EmptySmallSquare;":9723,"EmptyVerySmallSquare;":9643,"Eogon;":280,"Eopf;":[55349,56636],"Epsilon;":917,"Equal;":10869,"EqualTilde\
;":8770,"Equilibrium;":8652,"Escr;":8496,"Esim;":10867,"Eta;":919,Euml:203,"Euml;":203,"Exists;":8707,"ExponentialE;":8519,"Fcy;":1060,"Ffr;":[
55349,56585],"FilledSmallSquare;":9724,"FilledVerySmallSquare;":9642,"Fopf;":[55349,56637],"ForAll;":8704,"Fouriertrf;":8497,"Fscr;":8497,"G\
Jcy;":1027,GT:62,"GT;":62,"Gamma;":915,"Gammad;":988,"Gbreve;":286,"Gcedil;":290,"Gcirc;":284,"Gcy;":1043,"Gdot;":288,"Gfr;":[55349,56586],"\
Gg;":8921,"Gopf;":[55349,56638],"GreaterEqual;":8805,"GreaterEqualLess;":8923,"GreaterFullEqual;":8807,"GreaterGreater;":10914,"GreaterLess;":8823,
"GreaterSlantEqual;":10878,"GreaterTilde;":8819,"Gscr;":[55349,56482],"Gt;":8811,"HARDcy;":1066,"Hacek;":711,"Hat;":94,"Hcirc;":292,"Hfr;":8460,
"HilbertSpace;":8459,"Hopf;":8461,"HorizontalLine;":9472,"Hscr;":8459,"Hstrok;":294,"HumpDownHump;":8782,"HumpEqual;":8783,"IEcy;":1045,"IJl\
ig;":306,"IOcy;":1025,Iacute:205,"Iacute;":205,Icirc:206,"Icirc;":206,"Icy;":1048,"Idot;":304,"Ifr;":8465,Igrave:204,"Igrave;":204,"Im;":8465,
"Imacr;":298,"ImaginaryI;":8520,"Implies;":8658,"Int;":8748,"Integral;":8747,"Intersection;":8898,"InvisibleComma;":8291,"InvisibleTimes;":8290,
"Iogon;":302,"Iopf;":[55349,56640],"Iota;":921,"Iscr;":8464,"Itilde;":296,"Iukcy;":1030,Iuml:207,"Iuml;":207,"Jcirc;":308,"Jcy;":1049,"Jfr;":[
55349,56589],"Jopf;":[55349,56641],"Jscr;":[55349,56485],"Jsercy;":1032,"Jukcy;":1028,"KHcy;":1061,"KJcy;":1036,"Kappa;":922,"Kcedil;":310,"\
Kcy;":1050,"Kfr;":[55349,56590],"Kopf;":[55349,56642],"Kscr;":[55349,56486],"LJcy;":1033,LT:60,"LT;":60,"Lacute;":313,"Lambda;":923,"Lang;":10218,
"Laplacetrf;":8466,"Larr;":8606,"Lcaron;":317,"Lcedil;":315,"Lcy;":1051,"LeftAngleBracket;":10216,"LeftArrow;":8592,"LeftArrowBar;":8676,"Le\
ftArrowRightArrow;":8646,"LeftCeiling;":8968,"LeftDoubleBracket;":10214,"LeftDownTeeVector;":10593,"LeftDownVector;":8643,"LeftDownVectorBar\
;":10585,"LeftFloor;":8970,"LeftRightArrow;":8596,"LeftRightVector;":10574,"LeftTee;":8867,"LeftTeeArrow;":8612,"LeftTeeVector;":10586,"Left\
Triangle;":8882,"LeftTriangleBar;":10703,"LeftTriangleEqual;":8884,"LeftUpDownVector;":10577,"LeftUpTeeVector;":10592,"LeftUpVector;":8639,"\
LeftUpVectorBar;":10584,"LeftVector;":8636,"LeftVectorBar;":10578,"Leftarrow;":8656,"Leftrightarrow;":8660,"LessEqualGreater;":8922,"LessFul\
lEqual;":8806,"LessGreater;":8822,"LessLess;":10913,"LessSlantEqual;":10877,"LessTilde;":8818,"Lfr;":[55349,56591],"Ll;":8920,"Lleftarrow;":8666,
"Lmidot;":319,"LongLeftArrow;":10229,"LongLeftRightArrow;":10231,"LongRightArrow;":10230,"Longleftarrow;":10232,"Longleftrightarrow;":10234,
"Longrightarrow;":10233,"Lopf;":[55349,56643],"LowerLeftArrow;":8601,"LowerRightArrow;":8600,"Lscr;":8466,"Lsh;":8624,"Lstrok;":321,"Lt;":8810,
"Map;":10501,"Mcy;":1052,"MediumSpace;":8287,"Mellintrf;":8499,"Mfr;":[55349,56592],"MinusPlus;":8723,"Mopf;":[55349,56644],"Mscr;":8499,"Mu\
;":924,"NJcy;":1034,"Nacute;":323,"Ncaron;":327,"Ncedil;":325,"Ncy;":1053,"NegativeMediumSpace;":8203,"NegativeThickSpace;":8203,"NegativeTh\
inSpace;":8203,"NegativeVeryThinSpace;":8203,"NestedGreaterGreater;":8811,"NestedLessLess;":8810,"NewLine;":10,"Nfr;":[55349,56593],"NoBreak\
;":8288,"NonBreakingSpace;":160,"Nopf;":8469,"Not;":10988,"NotCongruent;":8802,"NotCupCap;":8813,"NotDoubleVerticalBar;":8742,"NotElement;":8713,
"NotEqual;":8800,"NotEqualTilde;":[8770,824],"NotExists;":8708,"NotGreater;":8815,"NotGreaterEqual;":8817,"NotGreaterFullEqual;":[8807,824],
"NotGreaterGreater;":[8811,824],"NotGreaterLess;":8825,"NotGreaterSlantEqual;":[10878,824],"NotGreaterTilde;":8821,"NotHumpDownHump;":[8782,
824],"NotHumpEqual;":[8783,824],"NotLeftTriangle;":8938,"NotLeftTriangleBar;":[10703,824],"NotLeftTriangleEqual;":8940,"NotLess;":8814,"NotL\
essEqual;":8816,"NotLessGreater;":8824,"NotLessLess;":[8810,824],"NotLessSlantEqual;":[10877,824],"NotLessTilde;":8820,"NotNestedGreaterGrea\
ter;":[10914,824],"NotNestedLessLess;":[10913,824],"NotPrecedes;":8832,"NotPrecedesEqual;":[10927,824],"NotPrecedesSlantEqual;":8928,"NotRev\
erseElement;":8716,"NotRightTriangle;":8939,"NotRightTriangleBar;":[10704,824],"NotRightTriangleEqual;":8941,"NotSquareSubset;":[8847,824],"\
NotSquareSubsetEqual;":8930,"NotSquareSuperset;":[8848,824],"NotSquareSupersetEqual;":8931,"NotSubset;":[8834,8402],"NotSubsetEqual;":8840,"\
NotSucceeds;":8833,"NotSucceedsEqual;":[10928,824],"NotSucceedsSlantEqual;":8929,"NotSucceedsTilde;":[8831,824],"NotSuperset;":[8835,8402],"\
NotSupersetEqual;":8841,"NotTilde;":8769,"NotTildeEqual;":8772,"NotTildeFullEqual;":8775,"NotTildeTilde;":8777,"NotVerticalBar;":8740,"Nscr;":[
55349,56489],Ntilde:209,"Ntilde;":209,"Nu;":925,"OElig;":338,Oacute:211,"Oacute;":211,Ocirc:212,"Ocirc;":212,"Ocy;":1054,"Odblac;":336,"Ofr;":[
55349,56594],Ograve:210,"Ograve;":210,"Omacr;":332,"Omega;":937,"Omicron;":927,"Oopf;":[55349,56646],"OpenCurlyDoubleQuote;":8220,"OpenCurly\
Quote;":8216,"Or;":10836,"Oscr;":[55349,56490],Oslash:216,"Oslash;":216,Otilde:213,"Otilde;":213,"Otimes;":10807,Ouml:214,"Ouml;":214,"OverB\
ar;":8254,"OverBrace;":9182,"OverBracket;":9140,"OverParenthesis;":9180,"PartialD;":8706,"Pcy;":1055,"Pfr;":[55349,56595],"Phi;":934,"Pi;":928,
"PlusMinus;":177,"Poincareplane;":8460,"Popf;":8473,"Pr;":10939,"Precedes;":8826,"PrecedesEqual;":10927,"PrecedesSlantEqual;":8828,"Precedes\
Tilde;":8830,"Prime;":8243,"Product;":8719,"Proportion;":8759,"Proportional;":8733,"Pscr;":[55349,56491],"Psi;":936,QUOT:34,"QUOT;":34,"Qfr;":[
55349,56596],"Qopf;":8474,"Qscr;":[55349,56492],"RBarr;":10512,REG:174,"REG;":174,"Racute;":340,"Rang;":10219,"Rarr;":8608,"Rarrtl;":10518,"\
Rcaron;":344,"Rcedil;":342,"Rcy;":1056,"Re;":8476,"ReverseElement;":8715,"ReverseEquilibrium;":8651,"ReverseUpEquilibrium;":10607,"Rfr;":8476,
"Rho;":929,"RightAngleBracket;":10217,"RightArrow;":8594,"RightArrowBar;":8677,"RightArrowLeftArrow;":8644,"RightCeiling;":8969,"RightDouble\
Bracket;":10215,"RightDownTeeVector;":10589,"RightDownVector;":8642,"RightDownVectorBar;":10581,"RightFloor;":8971,"RightTee;":8866,"RightTe\
eArrow;":8614,"RightTeeVector;":10587,"RightTriangle;":8883,"RightTriangleBar;":10704,"RightTriangleEqual;":8885,"RightUpDownVector;":10575,
"RightUpTeeVector;":10588,"RightUpVector;":8638,"RightUpVectorBar;":10580,"RightVector;":8640,"RightVectorBar;":10579,"Rightarrow;":8658,"Ro\
pf;":8477,"RoundImplies;":10608,"Rrightarrow;":8667,"Rscr;":8475,"Rsh;":8625,"RuleDelayed;":10740,"SHCHcy;":1065,"SHcy;":1064,"SOFTcy;":1068,
"Sacute;":346,"Sc;":10940,"Scaron;":352,"Scedil;":350,"Scirc;":348,"Scy;":1057,"Sfr;":[55349,56598],"ShortDownArrow;":8595,"ShortLeftArrow;":8592,
"ShortRightArrow;":8594,"ShortUpArrow;":8593,"Sigma;":931,"SmallCircle;":8728,"Sopf;":[55349,56650],"Sqrt;":8730,"Square;":9633,"SquareInter\
section;":8851,"SquareSubset;":8847,"SquareSubsetEqual;":8849,"SquareSuperset;":8848,"SquareSupersetEqual;":8850,"SquareUnion;":8852,"Sscr;":[
55349,56494],"Star;":8902,"Sub;":8912,"Subset;":8912,"SubsetEqual;":8838,"Succeeds;":8827,"SucceedsEqual;":10928,"SucceedsSlantEqual;":8829,
"SucceedsTilde;":8831,"SuchThat;":8715,"Sum;":8721,"Sup;":8913,"Superset;":8835,"SupersetEqual;":8839,"Supset;":8913,THORN:222,"THORN;":222,
"TRADE;":8482,"TSHcy;":1035,"TScy;":1062,"Tab;":9,"Tau;":932,"Tcaron;":356,"Tcedil;":354,"Tcy;":1058,"Tfr;":[55349,56599],"Therefore;":8756,
"Theta;":920,"ThickSpace;":[8287,8202],"ThinSpace;":8201,"Tilde;":8764,"TildeEqual;":8771,"TildeFullEqual;":8773,"TildeTilde;":8776,"Topf;":[
55349,56651],"TripleDot;":8411,"Tscr;":[55349,56495],"Tstrok;":358,Uacute:218,"Uacute;":218,"Uarr;":8607,"Uarrocir;":10569,"Ubrcy;":1038,"Ub\
reve;":364,Ucirc:219,"Ucirc;":219,"Ucy;":1059,"Udblac;":368,"Ufr;":[55349,56600],Ugrave:217,"Ugrave;":217,"Umacr;":362,"UnderBar;":95,"Under\
Brace;":9183,"UnderBracket;":9141,"UnderParenthesis;":9181,"Union;":8899,"UnionPlus;":8846,"Uogon;":370,"Uopf;":[55349,56652],"UpArrow;":8593,
"UpArrowBar;":10514,"UpArrowDownArrow;":8645,"UpDownArrow;":8597,"UpEquilibrium;":10606,"UpTee;":8869,"UpTeeArrow;":8613,"Uparrow;":8657,"Up\
downarrow;":8661,"UpperLeftArrow;":8598,"UpperRightArrow;":8599,"Upsi;":978,"Upsilon;":933,"Uring;":366,"Uscr;":[55349,56496],"Utilde;":360,
Uuml:220,"Uuml;":220,"VDash;":8875,"Vbar;":10987,"Vcy;":1042,"Vdash;":8873,"Vdashl;":10982,"Vee;":8897,"Verbar;":8214,"Vert;":8214,"Vertical\
Bar;":8739,"VerticalLine;":124,"VerticalSeparator;":10072,"VerticalTilde;":8768,"VeryThinSpace;":8202,"Vfr;":[55349,56601],"Vopf;":[55349,56653],
"Vscr;":[55349,56497],"Vvdash;":8874,"Wcirc;":372,"Wedge;":8896,"Wfr;":[55349,56602],"Wopf;":[55349,56654],"Wscr;":[55349,56498],"Xfr;":[55349,
56603],"Xi;":926,"Xopf;":[55349,56655],"Xscr;":[55349,56499],"YAcy;":1071,"YIcy;":1031,"YUcy;":1070,Yacute:221,"Yacute;":221,"Ycirc;":374,"Y\
cy;":1067,"Yfr;":[55349,56604],"Yopf;":[55349,56656],"Yscr;":[55349,56500],"Yuml;":376,"ZHcy;":1046,"Zacute;":377,"Zcaron;":381,"Zcy;":1047,
"Zdot;":379,"ZeroWidthSpace;":8203,"Zeta;":918,"Zfr;":8488,"Zopf;":8484,"Zscr;":[55349,56501],aacute:225,"aacute;":225,"abreve;":259,"ac;":8766,
"acE;":[8766,819],"acd;":8767,acirc:226,"acirc;":226,acute:180,"acute;":180,"acy;":1072,aelig:230,"aelig;":230,"af;":8289,"afr;":[55349,56606],
agrave:224,"agrave;":224,"alefsym;":8501,"aleph;":8501,"alpha;":945,"amacr;":257,"amalg;":10815,amp:38,"amp;":38,"and;":8743,"andand;":10837,
"andd;":10844,"andslope;":10840,"andv;":10842,"ang;":8736,"ange;":10660,"angle;":8736,"angmsd;":8737,"angmsdaa;":10664,"angmsdab;":10665,"an\
gmsdac;":10666,"angmsdad;":10667,"angmsdae;":10668,"angmsdaf;":10669,"angmsdag;":10670,"angmsdah;":10671,"angrt;":8735,"angrtvb;":8894,"angr\
tvbd;":10653,"angsph;":8738,"angst;":197,"angzarr;":9084,"aogon;":261,"aopf;":[55349,56658],"ap;":8776,"apE;":10864,"apacir;":10863,"ape;":8778,
"apid;":8779,"apos;":39,"approx;":8776,"approxeq;":8778,aring:229,"aring;":229,"ascr;":[55349,56502],"ast;":42,"asymp;":8776,"asympeq;":8781,
atilde:227,"atilde;":227,auml:228,"auml;":228,"awconint;":8755,"awint;":10769,"bNot;":10989,"backcong;":8780,"backepsilon;":1014,"backprime;":8245,
"backsim;":8765,"backsimeq;":8909,"barvee;":8893,"barwed;":8965,"barwedge;":8965,"bbrk;":9141,"bbrktbrk;":9142,"bcong;":8780,"bcy;":1073,"bd\
quo;":8222,"becaus;":8757,"because;":8757,"bemptyv;":10672,"bepsi;":1014,"bernou;":8492,"beta;":946,"beth;":8502,"between;":8812,"bfr;":[55349,
56607],"bigcap;":8898,"bigcirc;":9711,"bigcup;":8899,"bigodot;":10752,"bigoplus;":10753,"bigotimes;":10754,"bigsqcup;":10758,"bigstar;":9733,
"bigtriangledown;":9661,"bigtriangleup;":9651,"biguplus;":10756,"bigvee;":8897,"bigwedge;":8896,"bkarow;":10509,"blacklozenge;":10731,"black\
square;":9642,"blacktriangle;":9652,"blacktriangledown;":9662,"blacktriangleleft;":9666,"blacktriangleright;":9656,"blank;":9251,"blk12;":9618,
"blk14;":9617,"blk34;":9619,"block;":9608,"bne;":[61,8421],"bnequiv;":[8801,8421],"bnot;":8976,"bopf;":[55349,56659],"bot;":8869,"bottom;":8869,
"bowtie;":8904,"boxDL;":9559,"boxDR;":9556,"boxDl;":9558,"boxDr;":9555,"boxH;":9552,"boxHD;":9574,"boxHU;":9577,"boxHd;":9572,"boxHu;":9575,
"boxUL;":9565,"boxUR;":9562,"boxUl;":9564,"boxUr;":9561,"boxV;":9553,"boxVH;":9580,"boxVL;":9571,"boxVR;":9568,"boxVh;":9579,"boxVl;":9570,"\
boxVr;":9567,"boxbox;":10697,"boxdL;":9557,"boxdR;":9554,"boxdl;":9488,"boxdr;":9484,"boxh;":9472,"boxhD;":9573,"boxhU;":9576,"boxhd;":9516,
"boxhu;":9524,"boxminus;":8863,"boxplus;":8862,"boxtimes;":8864,"boxuL;":9563,"boxuR;":9560,"boxul;":9496,"boxur;":9492,"boxv;":9474,"boxvH;":9578,
"boxvL;":9569,"boxvR;":9566,"boxvh;":9532,"boxvl;":9508,"boxvr;":9500,"bprime;":8245,"breve;":728,brvbar:166,"brvbar;":166,"bscr;":[55349,56503],
"bsemi;":8271,"bsim;":8765,"bsime;":8909,"bsol;":92,"bsolb;":10693,"bsolhsub;":10184,"bull;":8226,"bullet;":8226,"bump;":8782,"bumpE;":10926,
"bumpe;":8783,"bumpeq;":8783,"cacute;":263,"cap;":8745,"capand;":10820,"capbrcup;":10825,"capcap;":10827,"capcup;":10823,"capdot;":10816,"ca\
ps;":[8745,65024],"caret;":8257,"caron;":711,"ccaps;":10829,"ccaron;":269,ccedil:231,"ccedil;":231,"ccirc;":265,"ccups;":10828,"ccupssm;":10832,
"cdot;":267,cedil:184,"cedil;":184,"cemptyv;":10674,cent:162,"cent;":162,"centerdot;":183,"cfr;":[55349,56608],"chcy;":1095,"check;":10003,"\
checkmark;":10003,"chi;":967,"cir;":9675,"cirE;":10691,"circ;":710,"circeq;":8791,"circlearrowleft;":8634,"circlearrowright;":8635,"circledR\
;":174,"circledS;":9416,"circledast;":8859,"circledcirc;":8858,"circleddash;":8861,"cire;":8791,"cirfnint;":10768,"cirmid;":10991,"cirscir;":10690,
"clubs;":9827,"clubsuit;":9827,"colon;":58,"colone;":8788,"coloneq;":8788,"comma;":44,"commat;":64,"comp;":8705,"compfn;":8728,"complement;":8705,
"complexes;":8450,"cong;":8773,"congdot;":10861,"conint;":8750,"copf;":[55349,56660],"coprod;":8720,copy:169,"copy;":169,"copysr;":8471,"cra\
rr;":8629,"cross;":10007,"cscr;":[55349,56504],"csub;":10959,"csube;":10961,"csup;":10960,"csupe;":10962,"ctdot;":8943,"cudarrl;":10552,"cud\
arrr;":10549,"cuepr;":8926,"cuesc;":8927,"cularr;":8630,"cularrp;":10557,"cup;":8746,"cupbrcap;":10824,"cupcap;":10822,"cupcup;":10826,"cupd\
ot;":8845,"cupor;":10821,"cups;":[8746,65024],"curarr;":8631,"curarrm;":10556,"curlyeqprec;":8926,"curlyeqsucc;":8927,"curlyvee;":8910,"curl\
ywedge;":8911,curren:164,"curren;":164,"curvearrowleft;":8630,"curvearrowright;":8631,"cuvee;":8910,"cuwed;":8911,"cwconint;":8754,"cwint;":8753,
"cylcty;":9005,"dArr;":8659,"dHar;":10597,"dagger;":8224,"daleth;":8504,"darr;":8595,"dash;":8208,"dashv;":8867,"dbkarow;":10511,"dblac;":733,
"dcaron;":271,"dcy;":1076,"dd;":8518,"ddagger;":8225,"ddarr;":8650,"ddotseq;":10871,deg:176,"deg;":176,"delta;":948,"demptyv;":10673,"dfisht\
;":10623,"dfr;":[55349,56609],"dharl;":8643,"dharr;":8642,"diam;":8900,"diamond;":8900,"diamondsuit;":9830,"diams;":9830,"die;":168,"digamma\
;":989,"disin;":8946,"div;":247,divide:247,"divide;":247,"divideontimes;":8903,"divonx;":8903,"djcy;":1106,"dlcorn;":8990,"dlcrop;":8973,"do\
llar;":36,"dopf;":[55349,56661],"dot;":729,"doteq;":8784,"doteqdot;":8785,"dotminus;":8760,"dotplus;":8724,"dotsquare;":8865,"doublebarwedge\
;":8966,"downarrow;":8595,"downdownarrows;":8650,"downharpoonleft;":8643,"downharpoonright;":8642,"drbkarow;":10512,"drcorn;":8991,"drcrop;":8972,
"dscr;":[55349,56505],"dscy;":1109,"dsol;":10742,"dstrok;":273,"dtdot;":8945,"dtri;":9663,"dtrif;":9662,"duarr;":8693,"duhar;":10607,"dwangl\
e;":10662,"dzcy;":1119,"dzigrarr;":10239,"eDDot;":10871,"eDot;":8785,eacute:233,"eacute;":233,"easter;":10862,"ecaron;":283,"ecir;":8790,ecirc:234,
"ecirc;":234,"ecolon;":8789,"ecy;":1101,"edot;":279,"ee;":8519,"efDot;":8786,"efr;":[55349,56610],"eg;":10906,egrave:232,"egrave;":232,"egs;":10902,
"egsdot;":10904,"el;":10905,"elinters;":9191,"ell;":8467,"els;":10901,"elsdot;":10903,"emacr;":275,"empty;":8709,"emptyset;":8709,"emptyv;":8709,
"emsp13;":8196,"emsp14;":8197,"emsp;":8195,"eng;":331,"ensp;":8194,"eogon;":281,"eopf;":[55349,56662],"epar;":8917,"eparsl;":10723,"eplus;":10865,
"epsi;":949,"epsilon;":949,"epsiv;":1013,"eqcirc;":8790,"eqcolon;":8789,"eqsim;":8770,"eqslantgtr;":10902,"eqslantless;":10901,"equals;":61,
"equest;":8799,"equiv;":8801,"equivDD;":10872,"eqvparsl;":10725,"erDot;":8787,"erarr;":10609,"escr;":8495,"esdot;":8784,"esim;":8770,"eta;":951,
eth:240,"eth;":240,euml:235,"euml;":235,"euro;":8364,"excl;":33,"exist;":8707,"expectation;":8496,"exponentiale;":8519,"fallingdotseq;":8786,
"fcy;":1092,"female;":9792,"ffilig;":64259,"fflig;":64256,"ffllig;":64260,"ffr;":[55349,56611],"filig;":64257,"fjlig;":[102,106],"flat;":9837,
"fllig;":64258,"fltns;":9649,"fnof;":402,"fopf;":[55349,56663],"forall;":8704,"fork;":8916,"forkv;":10969,"fpartint;":10765,frac12:189,"frac\
12;":189,"frac13;":8531,frac14:188,"frac14;":188,"frac15;":8533,"frac16;":8537,"frac18;":8539,"frac23;":8532,"frac25;":8534,frac34:190,"frac\
34;":190,"frac35;":8535,"frac38;":8540,"frac45;":8536,"frac56;":8538,"frac58;":8541,"frac78;":8542,"frasl;":8260,"frown;":8994,"fscr;":[55349,
56507],"gE;":8807,"gEl;":10892,"gacute;":501,"gamma;":947,"gammad;":989,"gap;":10886,"gbreve;":287,"gcirc;":285,"gcy;":1075,"gdot;":289,"ge;":8805,
"gel;":8923,"geq;":8805,"geqq;":8807,"geqslant;":10878,"ges;":10878,"gescc;":10921,"gesdot;":10880,"gesdoto;":10882,"gesdotol;":10884,"gesl;":[
8923,65024],"gesles;":10900,"gfr;":[55349,56612],"gg;":8811,"ggg;":8921,"gimel;":8503,"gjcy;":1107,"gl;":8823,"glE;":10898,"gla;":10917,"glj\
;":10916,"gnE;":8809,"gnap;":10890,"gnapprox;":10890,"gne;":10888,"gneq;":10888,"gneqq;":8809,"gnsim;":8935,"gopf;":[55349,56664],"grave;":96,
"gscr;":8458,"gsim;":8819,"gsime;":10894,"gsiml;":10896,gt:62,"gt;":62,"gtcc;":10919,"gtcir;":10874,"gtdot;":8919,"gtlPar;":10645,"gtquest;":10876,
"gtrapprox;":10886,"gtrarr;":10616,"gtrdot;":8919,"gtreqless;":8923,"gtreqqless;":10892,"gtrless;":8823,"gtrsim;":8819,"gvertneqq;":[8809,65024],
"gvnE;":[8809,65024],"hArr;":8660,"hairsp;":8202,"half;":189,"hamilt;":8459,"hardcy;":1098,"harr;":8596,"harrcir;":10568,"harrw;":8621,"hbar\
;":8463,"hcirc;":293,"hearts;":9829,"heartsuit;":9829,"hellip;":8230,"hercon;":8889,"hfr;":[55349,56613],"hksearow;":10533,"hkswarow;":10534,
"hoarr;":8703,"homtht;":8763,"hookleftarrow;":8617,"hookrightarrow;":8618,"hopf;":[55349,56665],"horbar;":8213,"hscr;":[55349,56509],"hslash\
;":8463,"hstrok;":295,"hybull;":8259,"hyphen;":8208,iacute:237,"iacute;":237,"ic;":8291,icirc:238,"icirc;":238,"icy;":1080,"iecy;":1077,iexcl:161,
"iexcl;":161,"iff;":8660,"ifr;":[55349,56614],igrave:236,"igrave;":236,"ii;":8520,"iiiint;":10764,"iiint;":8749,"iinfin;":10716,"iiota;":8489,
"ijlig;":307,"imacr;":299,"image;":8465,"imagline;":8464,"imagpart;":8465,"imath;":305,"imof;":8887,"imped;":437,"in;":8712,"incare;":8453,"\
infin;":8734,"infintie;":10717,"inodot;":305,"int;":8747,"intcal;":8890,"integers;":8484,"intercal;":8890,"intlarhk;":10775,"intprod;":10812,
"iocy;":1105,"iogon;":303,"iopf;":[55349,56666],"iota;":953,"iprod;":10812,iquest:191,"iquest;":191,"iscr;":[55349,56510],"isin;":8712,"isin\
E;":8953,"isindot;":8949,"isins;":8948,"isinsv;":8947,"isinv;":8712,"it;":8290,"itilde;":297,"iukcy;":1110,iuml:239,"iuml;":239,"jcirc;":309,
"jcy;":1081,"jfr;":[55349,56615],"jmath;":567,"jopf;":[55349,56667],"jscr;":[55349,56511],"jsercy;":1112,"jukcy;":1108,"kappa;":954,"kappav;":1008,
"kcedil;":311,"kcy;":1082,"kfr;":[55349,56616],"kgreen;":312,"khcy;":1093,"kjcy;":1116,"kopf;":[55349,56668],"kscr;":[55349,56512],"lAarr;":8666,
"lArr;":8656,"lAtail;":10523,"lBarr;":10510,"lE;":8806,"lEg;":10891,"lHar;":10594,"lacute;":314,"laemptyv;":10676,"lagran;":8466,"lambda;":955,
"lang;":10216,"langd;":10641,"langle;":10216,"lap;":10885,laquo:171,"laquo;":171,"larr;":8592,"larrb;":8676,"larrbfs;":10527,"larrfs;":10525,
"larrhk;":8617,"larrlp;":8619,"larrpl;":10553,"larrsim;":10611,"larrtl;":8610,"lat;":10923,"latail;":10521,"late;":10925,"lates;":[10925,65024],
"lbarr;":10508,"lbbrk;":10098,"lbrace;":123,"lbrack;":91,"lbrke;":10635,"lbrksld;":10639,"lbrkslu;":10637,"lcaron;":318,"lcedil;":316,"lceil\
;":8968,"lcub;":123,"lcy;":1083,"ldca;":10550,"ldquo;":8220,"ldquor;":8222,"ldrdhar;":10599,"ldrushar;":10571,"ldsh;":8626,"le;":8804,"lefta\
rrow;":8592,"leftarrowtail;":8610,"leftharpoondown;":8637,"leftharpoonup;":8636,"leftleftarrows;":8647,"leftrightarrow;":8596,"leftrightarro\
ws;":8646,"leftrightharpoons;":8651,"leftrightsquigarrow;":8621,"leftthreetimes;":8907,"leg;":8922,"leq;":8804,"leqq;":8806,"leqslant;":10877,
"les;":10877,"lescc;":10920,"lesdot;":10879,"lesdoto;":10881,"lesdotor;":10883,"lesg;":[8922,65024],"lesges;":10899,"lessapprox;":10885,"les\
sdot;":8918,"lesseqgtr;":8922,"lesseqqgtr;":10891,"lessgtr;":8822,"lesssim;":8818,"lfisht;":10620,"lfloor;":8970,"lfr;":[55349,56617],"lg;":8822,
"lgE;":10897,"lhard;":8637,"lharu;":8636,"lharul;":10602,"lhblk;":9604,"ljcy;":1113,"ll;":8810,"llarr;":8647,"llcorner;":8990,"llhard;":10603,
"lltri;":9722,"lmidot;":320,"lmoust;":9136,"lmoustache;":9136,"lnE;":8808,"lnap;":10889,"lnapprox;":10889,"lne;":10887,"lneq;":10887,"lneqq;":8808,
"lnsim;":8934,"loang;":10220,"loarr;":8701,"lobrk;":10214,"longleftarrow;":10229,"longleftrightarrow;":10231,"longmapsto;":10236,"longrighta\
rrow;":10230,"looparrowleft;":8619,"looparrowright;":8620,"lopar;":10629,"lopf;":[55349,56669],"loplus;":10797,"lotimes;":10804,"lowast;":8727,
"lowbar;":95,"loz;":9674,"lozenge;":9674,"lozf;":10731,"lpar;":40,"lparlt;":10643,"lrarr;":8646,"lrcorner;":8991,"lrhar;":8651,"lrhard;":10605,
"lrm;":8206,"lrtri;":8895,"lsaquo;":8249,"lscr;":[55349,56513],"lsh;":8624,"lsim;":8818,"lsime;":10893,"lsimg;":10895,"lsqb;":91,"lsquo;":8216,
"lsquor;":8218,"lstrok;":322,lt:60,"lt;":60,"ltcc;":10918,"ltcir;":10873,"ltdot;":8918,"lthree;":8907,"ltimes;":8905,"ltlarr;":10614,"ltques\
t;":10875,"ltrPar;":10646,"ltri;":9667,"ltrie;":8884,"ltrif;":9666,"lurdshar;":10570,"luruhar;":10598,"lvertneqq;":[8808,65024],"lvnE;":[8808,
65024],"mDDot;":8762,macr:175,"macr;":175,"male;":9794,"malt;":10016,"maltese;":10016,"map;":8614,"mapsto;":8614,"mapstodown;":8615,"mapstol\
eft;":8612,"mapstoup;":8613,"marker;":9646,"mcomma;":10793,"mcy;":1084,"mdash;":8212,"measuredangle;":8737,"mfr;":[55349,56618],"mho;":8487,
micro:181,"micro;":181,"mid;":8739,"midast;":42,"midcir;":10992,middot:183,"middot;":183,"minus;":8722,"minusb;":8863,"minusd;":8760,"minusd\
u;":10794,"mlcp;":10971,"mldr;":8230,"mnplus;":8723,"models;":8871,"mopf;":[55349,56670],"mp;":8723,"mscr;":[55349,56514],"mstpos;":8766,"mu\
;":956,"multimap;":8888,"mumap;":8888,"nGg;":[8921,824],"nGt;":[8811,8402],"nGtv;":[8811,824],"nLeftarrow;":8653,"nLeftrightarrow;":8654,"nL\
l;":[8920,824],"nLt;":[8810,8402],"nLtv;":[8810,824],"nRightarrow;":8655,"nVDash;":8879,"nVdash;":8878,"nabla;":8711,"nacute;":324,"nang;":[
8736,8402],"nap;":8777,"napE;":[10864,824],"napid;":[8779,824],"napos;":329,"napprox;":8777,"natur;":9838,"natural;":9838,"naturals;":8469,nbsp:160,
"nbsp;":160,"nbump;":[8782,824],"nbumpe;":[8783,824],"ncap;":10819,"ncaron;":328,"ncedil;":326,"ncong;":8775,"ncongdot;":[10861,824],"ncup;":10818,
"ncy;":1085,"ndash;":8211,"ne;":8800,"neArr;":8663,"nearhk;":10532,"nearr;":8599,"nearrow;":8599,"nedot;":[8784,824],"nequiv;":8802,"nesear;":10536,
"nesim;":[8770,824],"nexist;":8708,"nexists;":8708,"nfr;":[55349,56619],"ngE;":[8807,824],"nge;":8817,"ngeq;":8817,"ngeqq;":[8807,824],"ngeq\
slant;":[10878,824],"nges;":[10878,824],"ngsim;":8821,"ngt;":8815,"ngtr;":8815,"nhArr;":8654,"nharr;":8622,"nhpar;":10994,"ni;":8715,"nis;":8956,
"nisd;":8954,"niv;":8715,"njcy;":1114,"nlArr;":8653,"nlE;":[8806,824],"nlarr;":8602,"nldr;":8229,"nle;":8816,"nleftarrow;":8602,"nleftrighta\
rrow;":8622,"nleq;":8816,"nleqq;":[8806,824],"nleqslant;":[10877,824],"nles;":[10877,824],"nless;":8814,"nlsim;":8820,"nlt;":8814,"nltri;":8938,
"nltrie;":8940,"nmid;":8740,"nopf;":[55349,56671],not:172,"not;":172,"notin;":8713,"notinE;":[8953,824],"notindot;":[8949,824],"notinva;":8713,
"notinvb;":8951,"notinvc;":8950,"notni;":8716,"notniva;":8716,"notnivb;":8958,"notnivc;":8957,"npar;":8742,"nparallel;":8742,"nparsl;":[11005,
8421],"npart;":[8706,824],"npolint;":10772,"npr;":8832,"nprcue;":8928,"npre;":[10927,824],"nprec;":8832,"npreceq;":[10927,824],"nrArr;":8655,
"nrarr;":8603,"nrarrc;":[10547,824],"nrarrw;":[8605,824],"nrightarrow;":8603,"nrtri;":8939,"nrtrie;":8941,"nsc;":8833,"nsccue;":8929,"nsce;":[
10928,824],"nscr;":[55349,56515],"nshortmid;":8740,"nshortparallel;":8742,"nsim;":8769,"nsime;":8772,"nsimeq;":8772,"nsmid;":8740,"nspar;":8742,
"nsqsube;":8930,"nsqsupe;":8931,"nsub;":8836,"nsubE;":[10949,824],"nsube;":8840,"nsubset;":[8834,8402],"nsubseteq;":8840,"nsubseteqq;":[10949,
824],"nsucc;":8833,"nsucceq;":[10928,824],"nsup;":8837,"nsupE;":[10950,824],"nsupe;":8841,"nsupset;":[8835,8402],"nsupseteq;":8841,"nsupsete\
qq;":[10950,824],"ntgl;":8825,ntilde:241,"ntilde;":241,"ntlg;":8824,"ntriangleleft;":8938,"ntrianglelefteq;":8940,"ntriangleright;":8939,"nt\
rianglerighteq;":8941,"nu;":957,"num;":35,"numero;":8470,"numsp;":8199,"nvDash;":8877,"nvHarr;":10500,"nvap;":[8781,8402],"nvdash;":8876,"nv\
ge;":[8805,8402],"nvgt;":[62,8402],"nvinfin;":10718,"nvlArr;":10498,"nvle;":[8804,8402],"nvlt;":[60,8402],"nvltrie;":[8884,8402],"nvrArr;":10499,
"nvrtrie;":[8885,8402],"nvsim;":[8764,8402],"nwArr;":8662,"nwarhk;":10531,"nwarr;":8598,"nwarrow;":8598,"nwnear;":10535,"oS;":9416,oacute:243,
"oacute;":243,"oast;":8859,"ocir;":8858,ocirc:244,"ocirc;":244,"ocy;":1086,"odash;":8861,"odblac;":337,"odiv;":10808,"odot;":8857,"odsold;":10684,
"oelig;":339,"ofcir;":10687,"ofr;":[55349,56620],"ogon;":731,ograve:242,"ograve;":242,"ogt;":10689,"ohbar;":10677,"ohm;":937,"oint;":8750,"o\
larr;":8634,"olcir;":10686,"olcross;":10683,"oline;":8254,"olt;":10688,"omacr;":333,"omega;":969,"omicron;":959,"omid;":10678,"ominus;":8854,
"oopf;":[55349,56672],"opar;":10679,"operp;":10681,"oplus;":8853,"or;":8744,"orarr;":8635,"ord;":10845,"order;":8500,"orderof;":8500,ordf:170,
"ordf;":170,ordm:186,"ordm;":186,"origof;":8886,"oror;":10838,"orslope;":10839,"orv;":10843,"oscr;":8500,oslash:248,"oslash;":248,"osol;":8856,
otilde:245,"otilde;":245,"otimes;":8855,"otimesas;":10806,ouml:246,"ouml;":246,"ovbar;":9021,"par;":8741,para:182,"para;":182,"parallel;":8741,
"parsim;":10995,"parsl;":11005,"part;":8706,"pcy;":1087,"percnt;":37,"period;":46,"permil;":8240,"perp;":8869,"pertenk;":8241,"pfr;":[55349,
56621],"phi;":966,"phiv;":981,"phmmat;":8499,"phone;":9742,"pi;":960,"pitchfork;":8916,"piv;":982,"planck;":8463,"planckh;":8462,"plankv;":8463,
"plus;":43,"plusacir;":10787,"plusb;":8862,"pluscir;":10786,"plusdo;":8724,"plusdu;":10789,"pluse;":10866,plusmn:177,"plusmn;":177,"plussim;":10790,
"plustwo;":10791,"pm;":177,"pointint;":10773,"popf;":[55349,56673],pound:163,"pound;":163,"pr;":8826,"prE;":10931,"prap;":10935,"prcue;":8828,
"pre;":10927,"prec;":8826,"precapprox;":10935,"preccurlyeq;":8828,"preceq;":10927,"precnapprox;":10937,"precneqq;":10933,"precnsim;":8936,"p\
recsim;":8830,"prime;":8242,"primes;":8473,"prnE;":10933,"prnap;":10937,"prnsim;":8936,"prod;":8719,"profalar;":9006,"profline;":8978,"profs\
urf;":8979,"prop;":8733,"propto;":8733,"prsim;":8830,"prurel;":8880,"pscr;":[55349,56517],"psi;":968,"puncsp;":8200,"qfr;":[55349,56622],"qi\
nt;":10764,"qopf;":[55349,56674],"qprime;":8279,"qscr;":[55349,56518],"quaternions;":8461,"quatint;":10774,"quest;":63,"questeq;":8799,quot:34,
"quot;":34,"rAarr;":8667,"rArr;":8658,"rAtail;":10524,"rBarr;":10511,"rHar;":10596,"race;":[8765,817],"racute;":341,"radic;":8730,"raemptyv;":10675,
"rang;":10217,"rangd;":10642,"range;":10661,"rangle;":10217,raquo:187,"raquo;":187,"rarr;":8594,"rarrap;":10613,"rarrb;":8677,"rarrbfs;":10528,
"rarrc;":10547,"rarrfs;":10526,"rarrhk;":8618,"rarrlp;":8620,"rarrpl;":10565,"rarrsim;":10612,"rarrtl;":8611,"rarrw;":8605,"ratail;":10522,"\
ratio;":8758,"rationals;":8474,"rbarr;":10509,"rbbrk;":10099,"rbrace;":125,"rbrack;":93,"rbrke;":10636,"rbrksld;":10638,"rbrkslu;":10640,"rc\
aron;":345,"rcedil;":343,"rceil;":8969,"rcub;":125,"rcy;":1088,"rdca;":10551,"rdldhar;":10601,"rdquo;":8221,"rdquor;":8221,"rdsh;":8627,"rea\
l;":8476,"realine;":8475,"realpart;":8476,"reals;":8477,"rect;":9645,reg:174,"reg;":174,"rfisht;":10621,"rfloor;":8971,"rfr;":[55349,56623],
"rhard;":8641,"rharu;":8640,"rharul;":10604,"rho;":961,"rhov;":1009,"rightarrow;":8594,"rightarrowtail;":8611,"rightharpoondown;":8641,"righ\
tharpoonup;":8640,"rightleftarrows;":8644,"rightleftharpoons;":8652,"rightrightarrows;":8649,"rightsquigarrow;":8605,"rightthreetimes;":8908,
"ring;":730,"risingdotseq;":8787,"rlarr;":8644,"rlhar;":8652,"rlm;":8207,"rmoust;":9137,"rmoustache;":9137,"rnmid;":10990,"roang;":10221,"ro\
arr;":8702,"robrk;":10215,"ropar;":10630,"ropf;":[55349,56675],"roplus;":10798,"rotimes;":10805,"rpar;":41,"rpargt;":10644,"rppolint;":10770,
"rrarr;":8649,"rsaquo;":8250,"rscr;":[55349,56519],"rsh;":8625,"rsqb;":93,"rsquo;":8217,"rsquor;":8217,"rthree;":8908,"rtimes;":8906,"rtri;":9657,
"rtrie;":8885,"rtrif;":9656,"rtriltri;":10702,"ruluhar;":10600,"rx;":8478,"sacute;":347,"sbquo;":8218,"sc;":8827,"scE;":10932,"scap;":10936,
"scaron;":353,"sccue;":8829,"sce;":10928,"scedil;":351,"scirc;":349,"scnE;":10934,"scnap;":10938,"scnsim;":8937,"scpolint;":10771,"scsim;":8831,
"scy;":1089,"sdot;":8901,"sdotb;":8865,"sdote;":10854,"seArr;":8664,"searhk;":10533,"searr;":8600,"searrow;":8600,sect:167,"sect;":167,"semi\
;":59,"seswar;":10537,"setminus;":8726,"setmn;":8726,"sext;":10038,"sfr;":[55349,56624],"sfrown;":8994,"sharp;":9839,"shchcy;":1097,"shcy;":1096,
"shortmid;":8739,"shortparallel;":8741,shy:173,"shy;":173,"sigma;":963,"sigmaf;":962,"sigmav;":962,"sim;":8764,"simdot;":10858,"sime;":8771,
"simeq;":8771,"simg;":10910,"simgE;":10912,"siml;":10909,"simlE;":10911,"simne;":8774,"simplus;":10788,"simrarr;":10610,"slarr;":8592,"small\
setminus;":8726,"smashp;":10803,"smeparsl;":10724,"smid;":8739,"smile;":8995,"smt;":10922,"smte;":10924,"smtes;":[10924,65024],"softcy;":1100,
"sol;":47,"solb;":10692,"solbar;":9023,"sopf;":[55349,56676],"spades;":9824,"spadesuit;":9824,"spar;":8741,"sqcap;":8851,"sqcaps;":[8851,65024],
"sqcup;":8852,"sqcups;":[8852,65024],"sqsub;":8847,"sqsube;":8849,"sqsubset;":8847,"sqsubseteq;":8849,"sqsup;":8848,"sqsupe;":8850,"sqsupset\
;":8848,"sqsupseteq;":8850,"squ;":9633,"square;":9633,"squarf;":9642,"squf;":9642,"srarr;":8594,"sscr;":[55349,56520],"ssetmn;":8726,"ssmile\
;":8995,"sstarf;":8902,"star;":9734,"starf;":9733,"straightepsilon;":1013,"straightphi;":981,"strns;":175,"sub;":8834,"subE;":10949,"subdot;":10941,
"sube;":8838,"subedot;":10947,"submult;":10945,"subnE;":10955,"subne;":8842,"subplus;":10943,"subrarr;":10617,"subset;":8834,"subseteq;":8838,
"subseteqq;":10949,"subsetneq;":8842,"subsetneqq;":10955,"subsim;":10951,"subsub;":10965,"subsup;":10963,"succ;":8827,"succapprox;":10936,"s\
ucccurlyeq;":8829,"succeq;":10928,"succnapprox;":10938,"succneqq;":10934,"succnsim;":8937,"succsim;":8831,"sum;":8721,"sung;":9834,sup1:185,
"sup1;":185,sup2:178,"sup2;":178,sup3:179,"sup3;":179,"sup;":8835,"supE;":10950,"supdot;":10942,"supdsub;":10968,"supe;":8839,"supedot;":10948,
"suphsol;":10185,"suphsub;":10967,"suplarr;":10619,"supmult;":10946,"supnE;":10956,"supne;":8843,"supplus;":10944,"supset;":8835,"supseteq;":8839,
"supseteqq;":10950,"supsetneq;":8843,"supsetneqq;":10956,"supsim;":10952,"supsub;":10964,"supsup;":10966,"swArr;":8665,"swarhk;":10534,"swar\
r;":8601,"swarrow;":8601,"swnwar;":10538,szlig:223,"szlig;":223,"target;":8982,"tau;":964,"tbrk;":9140,"tcaron;":357,"tcedil;":355,"tcy;":1090,
"tdot;":8411,"telrec;":8981,"tfr;":[55349,56625],"there4;":8756,"therefore;":8756,"theta;":952,"thetasym;":977,"thetav;":977,"thickapprox;":8776,
"thicksim;":8764,"thinsp;":8201,"thkap;":8776,"thksim;":8764,thorn:254,"thorn;":254,"tilde;":732,times:215,"times;":215,"timesb;":8864,"time\
sbar;":10801,"timesd;":10800,"tint;":8749,"toea;":10536,"top;":8868,"topbot;":9014,"topcir;":10993,"topf;":[55349,56677],"topfork;":10970,"t\
osa;":10537,"tprime;":8244,"trade;":8482,"triangle;":9653,"triangledown;":9663,"triangleleft;":9667,"trianglelefteq;":8884,"triangleq;":8796,
"triangleright;":9657,"trianglerighteq;":8885,"tridot;":9708,"trie;":8796,"triminus;":10810,"triplus;":10809,"trisb;":10701,"tritime;":10811,
"trpezium;":9186,"tscr;":[55349,56521],"tscy;":1094,"tshcy;":1115,"tstrok;":359,"twixt;":8812,"twoheadleftarrow;":8606,"twoheadrightarrow;":8608,
"uArr;":8657,"uHar;":10595,uacute:250,"uacute;":250,"uarr;":8593,"ubrcy;":1118,"ubreve;":365,ucirc:251,"ucirc;":251,"ucy;":1091,"udarr;":8645,
"udblac;":369,"udhar;":10606,"ufisht;":10622,"ufr;":[55349,56626],ugrave:249,"ugrave;":249,"uharl;":8639,"uharr;":8638,"uhblk;":9600,"ulcorn\
;":8988,"ulcorner;":8988,"ulcrop;":8975,"ultri;":9720,"umacr;":363,uml:168,"uml;":168,"uogon;":371,"uopf;":[55349,56678],"uparrow;":8593,"up\
downarrow;":8597,"upharpoonleft;":8639,"upharpoonright;":8638,"uplus;":8846,"upsi;":965,"upsih;":978,"upsilon;":965,"upuparrows;":8648,"urco\
rn;":8989,"urcorner;":8989,"urcrop;":8974,"uring;":367,"urtri;":9721,"uscr;":[55349,56522],"utdot;":8944,"utilde;":361,"utri;":9653,"utrif;":9652,
"uuarr;":8648,uuml:252,"uuml;":252,"uwangle;":10663,"vArr;":8661,"vBar;":10984,"vBarv;":10985,"vDash;":8872,"vangrt;":10652,"varepsilon;":1013,
"varkappa;":1008,"varnothing;":8709,"varphi;":981,"varpi;":982,"varpropto;":8733,"varr;":8597,"varrho;":1009,"varsigma;":962,"varsubsetneq;":[
8842,65024],"varsubsetneqq;":[10955,65024],"varsupsetneq;":[8843,65024],"varsupsetneqq;":[10956,65024],"vartheta;":977,"vartriangleleft;":8882,
"vartriangleright;":8883,"vcy;":1074,"vdash;":8866,"vee;":8744,"veebar;":8891,"veeeq;":8794,"vellip;":8942,"verbar;":124,"vert;":124,"vfr;":[
55349,56627],"vltri;":8882,"vnsub;":[8834,8402],"vnsup;":[8835,8402],"vopf;":[55349,56679],"vprop;":8733,"vrtri;":8883,"vscr;":[55349,56523],
"vsubnE;":[10955,65024],"vsubne;":[8842,65024],"vsupnE;":[10956,65024],"vsupne;":[8843,65024],"vzigzag;":10650,"wcirc;":373,"wedbar;":10847,
"wedge;":8743,"wedgeq;":8793,"weierp;":8472,"wfr;":[55349,56628],"wopf;":[55349,56680],"wp;":8472,"wr;":8768,"wreath;":8768,"wscr;":[55349,56524],
"xcap;":8898,"xcirc;":9711,"xcup;":8899,"xdtri;":9661,"xfr;":[55349,56629],"xhArr;":10234,"xharr;":10231,"xi;":958,"xlArr;":10232,"xlarr;":10229,
"xmap;":10236,"xnis;":8955,"xodot;":10752,"xopf;":[55349,56681],"xoplus;":10753,"xotime;":10754,"xrArr;":10233,"xrarr;":10230,"xscr;":[55349,
56525],"xsqcup;":10758,"xuplus;":10756,"xutri;":9651,"xvee;":8897,"xwedge;":8896,yacute:253,"yacute;":253,"yacy;":1103,"ycirc;":375,"ycy;":1099,
yen:165,"yen;":165,"yfr;":[55349,56630],"yicy;":1111,"yopf;":[55349,56682],"yscr;":[55349,56526],"yucy;":1102,yuml:255,"yuml;":255,"zacute;":378,
"zcaron;":382,"zcy;":1079,"zdot;":380,"zeetrf;":8488,"zeta;":950,"zfr;":[55349,56631],"zhcy;":1078,"zigrarr;":8669,"zopf;":[55349,56683],"zs\
cr;":[55349,56527],"zwj;":8205,"zwnj;":8204},V0=/(A(?:Elig;?|MP;?|acute;?|breve;|c(?:irc;?|y;)|fr;|grave;?|lpha;|macr;|nd;|o(?:gon;|pf;)|pplyFunction;|ring;?|s(?:cr;|sign;)|tilde;?|uml;?)|B(?:a(?:ckslash;|r(?:v;|wed;))|cy;|e(?:cause;|rnoullis;|ta;)|fr;|opf;|reve;|scr;|umpeq;)|C(?:Hcy;|OPY;?|a(?:cute;|p(?:;|italDifferentialD;)|yleys;)|c(?:aron;|edil;?|irc;|onint;)|dot;|e(?:dilla;|nterDot;)|fr;|hi;|ircle(?:Dot;|Minus;|Plus;|Times;)|lo(?:ckwiseContourIntegral;|seCurly(?:DoubleQuote;|Quote;))|o(?:lon(?:;|e;)|n(?:gruent;|int;|tourIntegral;)|p(?:f;|roduct;)|unterClockwiseContourIntegral;)|ross;|scr;|up(?:;|Cap;))|D(?:D(?:;|otrahd;)|Jcy;|Scy;|Zcy;|a(?:gger;|rr;|shv;)|c(?:aron;|y;)|el(?:;|ta;)|fr;|i(?:a(?:critical(?:Acute;|Do(?:t;|ubleAcute;)|Grave;|Tilde;)|mond;)|fferentialD;)|o(?:pf;|t(?:;|Dot;|Equal;)|uble(?:ContourIntegral;|Do(?:t;|wnArrow;)|L(?:eft(?:Arrow;|RightArrow;|Tee;)|ong(?:Left(?:Arrow;|RightArrow;)|RightArrow;))|Right(?:Arrow;|Tee;)|Up(?:Arrow;|DownArrow;)|VerticalBar;)|wn(?:Arrow(?:;|Bar;|UpArrow;)|Breve;|Left(?:RightVector;|TeeVector;|Vector(?:;|Bar;))|Right(?:TeeVector;|Vector(?:;|Bar;))|Tee(?:;|Arrow;)|arrow;))|s(?:cr;|trok;))|E(?:NG;|TH;?|acute;?|c(?:aron;|irc;?|y;)|dot;|fr;|grave;?|lement;|m(?:acr;|pty(?:SmallSquare;|VerySmallSquare;))|o(?:gon;|pf;)|psilon;|qu(?:al(?:;|Tilde;)|ilibrium;)|s(?:cr;|im;)|ta;|uml;?|x(?:ists;|ponentialE;))|F(?:cy;|fr;|illed(?:SmallSquare;|VerySmallSquare;)|o(?:pf;|rAll;|uriertrf;)|scr;)|G(?:Jcy;|T;?|amma(?:;|d;)|breve;|c(?:edil;|irc;|y;)|dot;|fr;|g;|opf;|reater(?:Equal(?:;|Less;)|FullEqual;|Greater;|Less;|SlantEqual;|Tilde;)|scr;|t;)|H(?:ARDcy;|a(?:cek;|t;)|circ;|fr;|ilbertSpace;|o(?:pf;|rizontalLine;)|s(?:cr;|trok;)|ump(?:DownHump;|Equal;))|I(?:Ecy;|Jlig;|Ocy;|acute;?|c(?:irc;?|y;)|dot;|fr;|grave;?|m(?:;|a(?:cr;|ginaryI;)|plies;)|n(?:t(?:;|e(?:gral;|rsection;))|visible(?:Comma;|Times;))|o(?:gon;|pf;|ta;)|scr;|tilde;|u(?:kcy;|ml;?))|J(?:c(?:irc;|y;)|fr;|opf;|s(?:cr;|ercy;)|ukcy;)|K(?:Hcy;|Jcy;|appa;|c(?:edil;|y;)|fr;|opf;|scr;)|L(?:Jcy;|T;?|a(?:cute;|mbda;|ng;|placetrf;|rr;)|c(?:aron;|edil;|y;)|e(?:ft(?:A(?:ngleBracket;|rrow(?:;|Bar;|RightArrow;))|Ceiling;|Do(?:ubleBracket;|wn(?:TeeVector;|Vector(?:;|Bar;)))|Floor;|Right(?:Arrow;|Vector;)|T(?:ee(?:;|Arrow;|Vector;)|riangle(?:;|Bar;|Equal;))|Up(?:DownVector;|TeeVector;|Vector(?:;|Bar;))|Vector(?:;|Bar;)|arrow;|rightarrow;)|ss(?:EqualGreater;|FullEqual;|Greater;|Less;|SlantEqual;|Tilde;))|fr;|l(?:;|eftarrow;)|midot;|o(?:ng(?:Left(?:Arrow;|RightArrow;)|RightArrow;|left(?:arrow;|rightarrow;)|rightarrow;)|pf;|wer(?:LeftArrow;|RightArrow;))|s(?:cr;|h;|trok;)|t;)|M(?:ap;|cy;|e(?:diumSpace;|llintrf;)|fr;|inusPlus;|opf;|scr;|u;)|N(?:Jcy;|acute;|c(?:aron;|edil;|y;)|e(?:gative(?:MediumSpace;|Thi(?:ckSpace;|nSpace;)|VeryThinSpace;)|sted(?:GreaterGreater;|LessLess;)|wLine;)|fr;|o(?:Break;|nBreakingSpace;|pf;|t(?:;|C(?:ongruent;|upCap;)|DoubleVerticalBar;|E(?:lement;|qual(?:;|Tilde;)|xists;)|Greater(?:;|Equal;|FullEqual;|Greater;|Less;|SlantEqual;|Tilde;)|Hump(?:DownHump;|Equal;)|Le(?:ftTriangle(?:;|Bar;|Equal;)|ss(?:;|Equal;|Greater;|Less;|SlantEqual;|Tilde;))|Nested(?:GreaterGreater;|LessLess;)|Precedes(?:;|Equal;|SlantEqual;)|R(?:everseElement;|ightTriangle(?:;|Bar;|Equal;))|S(?:quareSu(?:bset(?:;|Equal;)|perset(?:;|Equal;))|u(?:bset(?:;|Equal;)|cceeds(?:;|Equal;|SlantEqual;|Tilde;)|perset(?:;|Equal;)))|Tilde(?:;|Equal;|FullEqual;|Tilde;)|VerticalBar;))|scr;|tilde;?|u;)|O(?:Elig;|acute;?|c(?:irc;?|y;)|dblac;|fr;|grave;?|m(?:acr;|ega;|icron;)|opf;|penCurly(?:DoubleQuote;|Quote;)|r;|s(?:cr;|lash;?)|ti(?:lde;?|mes;)|uml;?|ver(?:B(?:ar;|rac(?:e;|ket;))|Parenthesis;))|P(?:artialD;|cy;|fr;|hi;|i;|lusMinus;|o(?:incareplane;|pf;)|r(?:;|ecedes(?:;|Equal;|SlantEqual;|Tilde;)|ime;|o(?:duct;|portion(?:;|al;)))|s(?:cr;|i;))|Q(?:UOT;?|fr;|opf;|scr;)|R(?:Barr;|EG;?|a(?:cute;|ng;|rr(?:;|tl;))|c(?:aron;|edil;|y;)|e(?:;|verse(?:E(?:lement;|quilibrium;)|UpEquilibrium;))|fr;|ho;|ight(?:A(?:ngleBracket;|rrow(?:;|Bar;|LeftArrow;))|Ceiling;|Do(?:ubleBracket;|wn(?:TeeVector;|Vector(?:;|Bar;)))|Floor;|T(?:ee(?:;|Arrow;|Vector;)|riangle(?:;|Bar;|Equal;))|Up(?:DownVector;|TeeVector;|Vector(?:;|Bar;))|Vector(?:;|Bar;)|arrow;)|o(?:pf;|undImplies;)|rightarrow;|s(?:cr;|h;)|uleDelayed;)|S(?:H(?:CHcy;|cy;)|OFTcy;|acute;|c(?:;|aron;|edil;|irc;|y;)|fr;|hort(?:DownArrow;|LeftArrow;|RightArrow;|UpArrow;)|igma;|mallCircle;|opf;|q(?:rt;|uare(?:;|Intersection;|Su(?:bset(?:;|Equal;)|perset(?:;|Equal;))|Union;))|scr;|tar;|u(?:b(?:;|set(?:;|Equal;))|c(?:ceeds(?:;|Equal;|SlantEqual;|Tilde;)|hThat;)|m;|p(?:;|erset(?:;|Equal;)|set;)))|T(?:HORN;?|RADE;|S(?:Hcy;|cy;)|a(?:b;|u;)|c(?:aron;|edil;|y;)|fr;|h(?:e(?:refore;|ta;)|i(?:ckSpace;|nSpace;))|ilde(?:;|Equal;|FullEqual;|Tilde;)|opf;|ripleDot;|s(?:cr;|trok;))|U(?:a(?:cute;?|rr(?:;|ocir;))|br(?:cy;|eve;)|c(?:irc;?|y;)|dblac;|fr;|grave;?|macr;|n(?:der(?:B(?:ar;|rac(?:e;|ket;))|Parenthesis;)|ion(?:;|Plus;))|o(?:gon;|pf;)|p(?:Arrow(?:;|Bar;|DownArrow;)|DownArrow;|Equilibrium;|Tee(?:;|Arrow;)|arrow;|downarrow;|per(?:LeftArrow;|RightArrow;)|si(?:;|lon;))|ring;|scr;|tilde;|uml;?)|V(?:Dash;|bar;|cy;|dash(?:;|l;)|e(?:e;|r(?:bar;|t(?:;|ical(?:Bar;|Line;|Separator;|Tilde;))|yThinSpace;))|fr;|opf;|scr;|vdash;)|W(?:circ;|edge;|fr;|opf;|scr;)|X(?:fr;|i;|opf;|scr;)|Y(?:Acy;|Icy;|Ucy;|acute;?|c(?:irc;|y;)|fr;|opf;|scr;|uml;)|Z(?:Hcy;|acute;|c(?:aron;|y;)|dot;|e(?:roWidthSpace;|ta;)|fr;|opf;|scr;)|a(?:acute;?|breve;|c(?:;|E;|d;|irc;?|ute;?|y;)|elig;?|f(?:;|r;)|grave;?|l(?:e(?:fsym;|ph;)|pha;)|m(?:a(?:cr;|lg;)|p;?)|n(?:d(?:;|and;|d;|slope;|v;)|g(?:;|e;|le;|msd(?:;|a(?:a;|b;|c;|d;|e;|f;|g;|h;))|rt(?:;|vb(?:;|d;))|s(?:ph;|t;)|zarr;))|o(?:gon;|pf;)|p(?:;|E;|acir;|e;|id;|os;|prox(?:;|eq;))|ring;?|s(?:cr;|t;|ymp(?:;|eq;))|tilde;?|uml;?|w(?:conint;|int;))|b(?:Not;|a(?:ck(?:cong;|epsilon;|prime;|sim(?:;|eq;))|r(?:vee;|wed(?:;|ge;)))|brk(?:;|tbrk;)|c(?:ong;|y;)|dquo;|e(?:caus(?:;|e;)|mptyv;|psi;|rnou;|t(?:a;|h;|ween;))|fr;|ig(?:c(?:ap;|irc;|up;)|o(?:dot;|plus;|times;)|s(?:qcup;|tar;)|triangle(?:down;|up;)|uplus;|vee;|wedge;)|karow;|l(?:a(?:ck(?:lozenge;|square;|triangle(?:;|down;|left;|right;))|nk;)|k(?:1(?:2;|4;)|34;)|ock;)|n(?:e(?:;|quiv;)|ot;)|o(?:pf;|t(?:;|tom;)|wtie;|x(?:D(?:L;|R;|l;|r;)|H(?:;|D;|U;|d;|u;)|U(?:L;|R;|l;|r;)|V(?:;|H;|L;|R;|h;|l;|r;)|box;|d(?:L;|R;|l;|r;)|h(?:;|D;|U;|d;|u;)|minus;|plus;|times;|u(?:L;|R;|l;|r;)|v(?:;|H;|L;|R;|h;|l;|r;)))|prime;|r(?:eve;|vbar;?)|s(?:cr;|emi;|im(?:;|e;)|ol(?:;|b;|hsub;))|u(?:ll(?:;|et;)|mp(?:;|E;|e(?:;|q;))))|c(?:a(?:cute;|p(?:;|and;|brcup;|c(?:ap;|up;)|dot;|s;)|r(?:et;|on;))|c(?:a(?:ps;|ron;)|edil;?|irc;|ups(?:;|sm;))|dot;|e(?:dil;?|mptyv;|nt(?:;|erdot;|))|fr;|h(?:cy;|eck(?:;|mark;)|i;)|ir(?:;|E;|c(?:;|eq;|le(?:arrow(?:left;|right;)|d(?:R;|S;|ast;|circ;|dash;)))|e;|fnint;|mid;|scir;)|lubs(?:;|uit;)|o(?:lon(?:;|e(?:;|q;))|m(?:ma(?:;|t;)|p(?:;|fn;|le(?:ment;|xes;)))|n(?:g(?:;|dot;)|int;)|p(?:f;|rod;|y(?:;|sr;|)))|r(?:arr;|oss;)|s(?:cr;|u(?:b(?:;|e;)|p(?:;|e;)))|tdot;|u(?:darr(?:l;|r;)|e(?:pr;|sc;)|larr(?:;|p;)|p(?:;|brcap;|c(?:ap;|up;)|dot;|or;|s;)|r(?:arr(?:;|m;)|ly(?:eq(?:prec;|succ;)|vee;|wedge;)|ren;?|vearrow(?:left;|right;))|vee;|wed;)|w(?:conint;|int;)|ylcty;)|d(?:Arr;|Har;|a(?:gger;|leth;|rr;|sh(?:;|v;))|b(?:karow;|lac;)|c(?:aron;|y;)|d(?:;|a(?:gger;|rr;)|otseq;)|e(?:g;?|lta;|mptyv;)|f(?:isht;|r;)|har(?:l;|r;)|i(?:am(?:;|ond(?:;|suit;)|s;)|e;|gamma;|sin;|v(?:;|ide(?:;|ontimes;|)|onx;))|jcy;|lc(?:orn;|rop;)|o(?:llar;|pf;|t(?:;|eq(?:;|dot;)|minus;|plus;|square;)|ublebarwedge;|wn(?:arrow;|downarrows;|harpoon(?:left;|right;)))|r(?:bkarow;|c(?:orn;|rop;))|s(?:c(?:r;|y;)|ol;|trok;)|t(?:dot;|ri(?:;|f;))|u(?:arr;|har;)|wangle;|z(?:cy;|igrarr;))|e(?:D(?:Dot;|ot;)|a(?:cute;?|ster;)|c(?:aron;|ir(?:;|c;?)|olon;|y;)|dot;|e;|f(?:Dot;|r;)|g(?:;|rave;?|s(?:;|dot;))|l(?:;|inters;|l;|s(?:;|dot;))|m(?:acr;|pty(?:;|set;|v;)|sp(?:1(?:3;|4;)|;))|n(?:g;|sp;)|o(?:gon;|pf;)|p(?:ar(?:;|sl;)|lus;|si(?:;|lon;|v;))|q(?:c(?:irc;|olon;)|s(?:im;|lant(?:gtr;|less;))|u(?:als;|est;|iv(?:;|DD;))|vparsl;)|r(?:Dot;|arr;)|s(?:cr;|dot;|im;)|t(?:a;|h;?)|u(?:ml;?|ro;)|x(?:cl;|ist;|p(?:ectation;|onentiale;)))|f(?:allingdotseq;|cy;|emale;|f(?:ilig;|l(?:ig;|lig;)|r;)|ilig;|jlig;|l(?:at;|lig;|tns;)|nof;|o(?:pf;|r(?:all;|k(?:;|v;)))|partint;|r(?:a(?:c(?:1(?:2;?|3;|4;?|5;|6;|8;)|2(?:3;|5;)|3(?:4;?|5;|8;)|45;|5(?:6;|8;)|78;)|sl;)|own;)|scr;)|g(?:E(?:;|l;)|a(?:cute;|mma(?:;|d;)|p;)|breve;|c(?:irc;|y;)|dot;|e(?:;|l;|q(?:;|q;|slant;)|s(?:;|cc;|dot(?:;|o(?:;|l;))|l(?:;|es;)))|fr;|g(?:;|g;)|imel;|jcy;|l(?:;|E;|a;|j;)|n(?:E;|ap(?:;|prox;)|e(?:;|q(?:;|q;))|sim;)|opf;|rave;|s(?:cr;|im(?:;|e;|l;))|t(?:;|c(?:c;|ir;)|dot;|lPar;|quest;|r(?:a(?:pprox;|rr;)|dot;|eq(?:less;|qless;)|less;|sim;)|)|v(?:ertneqq;|nE;))|h(?:Arr;|a(?:irsp;|lf;|milt;|r(?:dcy;|r(?:;|cir;|w;)))|bar;|circ;|e(?:arts(?:;|uit;)|llip;|rcon;)|fr;|ks(?:earow;|warow;)|o(?:arr;|mtht;|ok(?:leftarrow;|rightarrow;)|pf;|rbar;)|s(?:cr;|lash;|trok;)|y(?:bull;|phen;))|i(?:acute;?|c(?:;|irc;?|y;)|e(?:cy;|xcl;?)|f(?:f;|r;)|grave;?|i(?:;|i(?:int;|nt;)|nfin;|ota;)|jlig;|m(?:a(?:cr;|g(?:e;|line;|part;)|th;)|of;|ped;)|n(?:;|care;|fin(?:;|tie;)|odot;|t(?:;|cal;|e(?:gers;|rcal;)|larhk;|prod;))|o(?:cy;|gon;|pf;|ta;)|prod;|quest;?|s(?:cr;|in(?:;|E;|dot;|s(?:;|v;)|v;))|t(?:;|ilde;)|u(?:kcy;|ml;?))|j(?:c(?:irc;|y;)|fr;|math;|opf;|s(?:cr;|ercy;)|ukcy;)|k(?:appa(?:;|v;)|c(?:edil;|y;)|fr;|green;|hcy;|jcy;|opf;|scr;)|l(?:A(?:arr;|rr;|tail;)|Barr;|E(?:;|g;)|Har;|a(?:cute;|emptyv;|gran;|mbda;|ng(?:;|d;|le;)|p;|quo;?|rr(?:;|b(?:;|fs;)|fs;|hk;|lp;|pl;|sim;|tl;)|t(?:;|ail;|e(?:;|s;)))|b(?:arr;|brk;|r(?:ac(?:e;|k;)|k(?:e;|sl(?:d;|u;))))|c(?:aron;|e(?:dil;|il;)|ub;|y;)|d(?:ca;|quo(?:;|r;)|r(?:dhar;|ushar;)|sh;)|e(?:;|ft(?:arrow(?:;|tail;)|harpoon(?:down;|up;)|leftarrows;|right(?:arrow(?:;|s;)|harpoons;|squigarrow;)|threetimes;)|g;|q(?:;|q;|slant;)|s(?:;|cc;|dot(?:;|o(?:;|r;))|g(?:;|es;)|s(?:approx;|dot;|eq(?:gtr;|qgtr;)|gtr;|sim;)))|f(?:isht;|loor;|r;)|g(?:;|E;)|h(?:ar(?:d;|u(?:;|l;))|blk;)|jcy;|l(?:;|arr;|corner;|hard;|tri;)|m(?:idot;|oust(?:;|ache;))|n(?:E;|ap(?:;|prox;)|e(?:;|q(?:;|q;))|sim;)|o(?:a(?:ng;|rr;)|brk;|ng(?:left(?:arrow;|rightarrow;)|mapsto;|rightarrow;)|oparrow(?:left;|right;)|p(?:ar;|f;|lus;)|times;|w(?:ast;|bar;)|z(?:;|enge;|f;))|par(?:;|lt;)|r(?:arr;|corner;|har(?:;|d;)|m;|tri;)|s(?:aquo;|cr;|h;|im(?:;|e;|g;)|q(?:b;|uo(?:;|r;))|trok;)|t(?:;|c(?:c;|ir;)|dot;|hree;|imes;|larr;|quest;|r(?:Par;|i(?:;|e;|f;))|)|ur(?:dshar;|uhar;)|v(?:ertneqq;|nE;))|m(?:DDot;|a(?:cr;?|l(?:e;|t(?:;|ese;))|p(?:;|sto(?:;|down;|left;|up;))|rker;)|c(?:omma;|y;)|dash;|easuredangle;|fr;|ho;|i(?:cro;?|d(?:;|ast;|cir;|dot;?)|nus(?:;|b;|d(?:;|u;)))|l(?:cp;|dr;)|nplus;|o(?:dels;|pf;)|p;|s(?:cr;|tpos;)|u(?:;|ltimap;|map;))|n(?:G(?:g;|t(?:;|v;))|L(?:eft(?:arrow;|rightarrow;)|l;|t(?:;|v;))|Rightarrow;|V(?:Dash;|dash;)|a(?:bla;|cute;|ng;|p(?:;|E;|id;|os;|prox;)|tur(?:;|al(?:;|s;)))|b(?:sp;?|ump(?:;|e;))|c(?:a(?:p;|ron;)|edil;|ong(?:;|dot;)|up;|y;)|dash;|e(?:;|Arr;|ar(?:hk;|r(?:;|ow;))|dot;|quiv;|s(?:ear;|im;)|xist(?:;|s;))|fr;|g(?:E;|e(?:;|q(?:;|q;|slant;)|s;)|sim;|t(?:;|r;))|h(?:Arr;|arr;|par;)|i(?:;|s(?:;|d;)|v;)|jcy;|l(?:Arr;|E;|arr;|dr;|e(?:;|ft(?:arrow;|rightarrow;)|q(?:;|q;|slant;)|s(?:;|s;))|sim;|t(?:;|ri(?:;|e;)))|mid;|o(?:pf;|t(?:;|in(?:;|E;|dot;|v(?:a;|b;|c;))|ni(?:;|v(?:a;|b;|c;))|))|p(?:ar(?:;|allel;|sl;|t;)|olint;|r(?:;|cue;|e(?:;|c(?:;|eq;))))|r(?:Arr;|arr(?:;|c;|w;)|ightarrow;|tri(?:;|e;))|s(?:c(?:;|cue;|e;|r;)|hort(?:mid;|parallel;)|im(?:;|e(?:;|q;))|mid;|par;|qsu(?:be;|pe;)|u(?:b(?:;|E;|e;|set(?:;|eq(?:;|q;)))|cc(?:;|eq;)|p(?:;|E;|e;|set(?:;|eq(?:;|q;)))))|t(?:gl;|ilde;?|lg;|riangle(?:left(?:;|eq;)|right(?:;|eq;)))|u(?:;|m(?:;|ero;|sp;))|v(?:Dash;|Harr;|ap;|dash;|g(?:e;|t;)|infin;|l(?:Arr;|e;|t(?:;|rie;))|r(?:Arr;|trie;)|sim;)|w(?:Arr;|ar(?:hk;|r(?:;|ow;))|near;))|o(?:S;|a(?:cute;?|st;)|c(?:ir(?:;|c;?)|y;)|d(?:ash;|blac;|iv;|ot;|sold;)|elig;|f(?:cir;|r;)|g(?:on;|rave;?|t;)|h(?:bar;|m;)|int;|l(?:arr;|c(?:ir;|ross;)|ine;|t;)|m(?:acr;|ega;|i(?:cron;|d;|nus;))|opf;|p(?:ar;|erp;|lus;)|r(?:;|arr;|d(?:;|er(?:;|of;)|f;?|m;?)|igof;|or;|slope;|v;)|s(?:cr;|lash;?|ol;)|ti(?:lde;?|mes(?:;|as;))|uml;?|vbar;)|p(?:ar(?:;|a(?:;|llel;|)|s(?:im;|l;)|t;)|cy;|er(?:cnt;|iod;|mil;|p;|tenk;)|fr;|h(?:i(?:;|v;)|mmat;|one;)|i(?:;|tchfork;|v;)|l(?:an(?:ck(?:;|h;)|kv;)|us(?:;|acir;|b;|cir;|d(?:o;|u;)|e;|mn;?|sim;|two;))|m;|o(?:intint;|pf;|und;?)|r(?:;|E;|ap;|cue;|e(?:;|c(?:;|approx;|curlyeq;|eq;|n(?:approx;|eqq;|sim;)|sim;))|ime(?:;|s;)|n(?:E;|ap;|sim;)|o(?:d;|f(?:alar;|line;|surf;)|p(?:;|to;))|sim;|urel;)|s(?:cr;|i;)|uncsp;)|q(?:fr;|int;|opf;|prime;|scr;|u(?:at(?:ernions;|int;)|est(?:;|eq;)|ot;?))|r(?:A(?:arr;|rr;|tail;)|Barr;|Har;|a(?:c(?:e;|ute;)|dic;|emptyv;|ng(?:;|d;|e;|le;)|quo;?|rr(?:;|ap;|b(?:;|fs;)|c;|fs;|hk;|lp;|pl;|sim;|tl;|w;)|t(?:ail;|io(?:;|nals;)))|b(?:arr;|brk;|r(?:ac(?:e;|k;)|k(?:e;|sl(?:d;|u;))))|c(?:aron;|e(?:dil;|il;)|ub;|y;)|d(?:ca;|ldhar;|quo(?:;|r;)|sh;)|e(?:al(?:;|ine;|part;|s;)|ct;|g;?)|f(?:isht;|loor;|r;)|h(?:ar(?:d;|u(?:;|l;))|o(?:;|v;))|i(?:ght(?:arrow(?:;|tail;)|harpoon(?:down;|up;)|left(?:arrows;|harpoons;)|rightarrows;|squigarrow;|threetimes;)|ng;|singdotseq;)|l(?:arr;|har;|m;)|moust(?:;|ache;)|nmid;|o(?:a(?:ng;|rr;)|brk;|p(?:ar;|f;|lus;)|times;)|p(?:ar(?:;|gt;)|polint;)|rarr;|s(?:aquo;|cr;|h;|q(?:b;|uo(?:;|r;)))|t(?:hree;|imes;|ri(?:;|e;|f;|ltri;))|uluhar;|x;)|s(?:acute;|bquo;|c(?:;|E;|a(?:p;|ron;)|cue;|e(?:;|dil;)|irc;|n(?:E;|ap;|sim;)|polint;|sim;|y;)|dot(?:;|b;|e;)|e(?:Arr;|ar(?:hk;|r(?:;|ow;))|ct;?|mi;|swar;|tm(?:inus;|n;)|xt;)|fr(?:;|own;)|h(?:arp;|c(?:hcy;|y;)|ort(?:mid;|parallel;)|y;?)|i(?:gma(?:;|f;|v;)|m(?:;|dot;|e(?:;|q;)|g(?:;|E;)|l(?:;|E;)|ne;|plus;|rarr;))|larr;|m(?:a(?:llsetminus;|shp;)|eparsl;|i(?:d;|le;)|t(?:;|e(?:;|s;)))|o(?:ftcy;|l(?:;|b(?:;|ar;))|pf;)|pa(?:des(?:;|uit;)|r;)|q(?:c(?:ap(?:;|s;)|up(?:;|s;))|su(?:b(?:;|e;|set(?:;|eq;))|p(?:;|e;|set(?:;|eq;)))|u(?:;|ar(?:e;|f;)|f;))|rarr;|s(?:cr;|etmn;|mile;|tarf;)|t(?:ar(?:;|f;)|r(?:aight(?:epsilon;|phi;)|ns;))|u(?:b(?:;|E;|dot;|e(?:;|dot;)|mult;|n(?:E;|e;)|plus;|rarr;|s(?:et(?:;|eq(?:;|q;)|neq(?:;|q;))|im;|u(?:b;|p;)))|cc(?:;|approx;|curlyeq;|eq;|n(?:approx;|eqq;|sim;)|sim;)|m;|ng;|p(?:1;?|2;?|3;?|;|E;|d(?:ot;|sub;)|e(?:;|dot;)|hs(?:ol;|ub;)|larr;|mult;|n(?:E;|e;)|plus;|s(?:et(?:;|eq(?:;|q;)|neq(?:;|q;))|im;|u(?:b;|p;))))|w(?:Arr;|ar(?:hk;|r(?:;|ow;))|nwar;)|zlig;?)|t(?:a(?:rget;|u;)|brk;|c(?:aron;|edil;|y;)|dot;|elrec;|fr;|h(?:e(?:re(?:4;|fore;)|ta(?:;|sym;|v;))|i(?:ck(?:approx;|sim;)|nsp;)|k(?:ap;|sim;)|orn;?)|i(?:lde;|mes(?:;|b(?:;|ar;)|d;|)|nt;)|o(?:ea;|p(?:;|bot;|cir;|f(?:;|ork;))|sa;)|prime;|r(?:ade;|i(?:angle(?:;|down;|left(?:;|eq;)|q;|right(?:;|eq;))|dot;|e;|minus;|plus;|sb;|time;)|pezium;)|s(?:c(?:r;|y;)|hcy;|trok;)|w(?:ixt;|ohead(?:leftarrow;|rightarrow;)))|u(?:Arr;|Har;|a(?:cute;?|rr;)|br(?:cy;|eve;)|c(?:irc;?|y;)|d(?:arr;|blac;|har;)|f(?:isht;|r;)|grave;?|h(?:ar(?:l;|r;)|blk;)|l(?:c(?:orn(?:;|er;)|rop;)|tri;)|m(?:acr;|l;?)|o(?:gon;|pf;)|p(?:arrow;|downarrow;|harpoon(?:left;|right;)|lus;|si(?:;|h;|lon;)|uparrows;)|r(?:c(?:orn(?:;|er;)|rop;)|ing;|tri;)|scr;|t(?:dot;|ilde;|ri(?:;|f;))|u(?:arr;|ml;?)|wangle;)|v(?:Arr;|Bar(?:;|v;)|Dash;|a(?:ngrt;|r(?:epsilon;|kappa;|nothing;|p(?:hi;|i;|ropto;)|r(?:;|ho;)|s(?:igma;|u(?:bsetneq(?:;|q;)|psetneq(?:;|q;)))|t(?:heta;|riangle(?:left;|right;))))|cy;|dash;|e(?:e(?:;|bar;|eq;)|llip;|r(?:bar;|t;))|fr;|ltri;|nsu(?:b;|p;)|opf;|prop;|rtri;|s(?:cr;|u(?:bn(?:E;|e;)|pn(?:E;|e;)))|zigzag;)|w(?:circ;|e(?:d(?:bar;|ge(?:;|q;))|ierp;)|fr;|opf;|p;|r(?:;|eath;)|scr;)|x(?:c(?:ap;|irc;|up;)|dtri;|fr;|h(?:Arr;|arr;)|i;|l(?:Arr;|arr;)|map;|nis;|o(?:dot;|p(?:f;|lus;)|time;)|r(?:Arr;|arr;)|s(?:cr;|qcup;)|u(?:plus;|tri;)|vee;|wedge;)|y(?:ac(?:ute;?|y;)|c(?:irc;|y;)|en;?|fr;|icy;|opf;|scr;|u(?:cy;|ml;?))|z(?:acute;|c(?:aron;|y;)|dot;|e(?:etrf;|ta;)|fr;|hcy;|igrarr;|opf;|scr;|w(?:j;|nj;)))|[\s\S]/g,
Nx=32,Sx=/[^\r"&\u0000]+/g,Cx=/[^\r'&\u0000]+/g,Ax=/[^\r\t\n\f &>\u0000]+/g,kx=/[^\r\t\n\f \/>A-Z\u0000]+/g,Dx=/[^\r\t\n\f \/=>A-Z\u0000]+/g,
Lx=/[^\]\r\u0000\uffff]*/g,Mx=/[^&<\r\u0000\uffff]*/g,G0=/[^<\r\u0000\uffff]*/g,Ox=/[^\r\u0000\uffff]*/g,z0=/(?:(\/)?([a-z]+)>)|[\s\S]/g,K0=/(?:([-a-z]+)[ \t\n\f]*=[ \t\n\f]*('[^'&\r\u0000]*'|"[^"&\r\u0000]*"|[^\t\n\r\f "&'\u0000>][^&> \t\n\r\f\u0000]*[ \t\n\f]))|[\s\S]/g,
Pn=/[^\x09\x0A\x0C\x0D\x20]/,wi=/[^\x09\x0A\x0C\x0D\x20]/g,Ix=/[^\x00\x09\x0A\x0C\x0D\x20]/,Dt=/^[\x09\x0A\x0C\x0D\x20]+/,Un=/\x00/g;function pe(e){
var t=16384;if(e.length<t)return String.fromCharCode.apply(String,e);for(var r="",n=0;n<e.length;n+=t)r+=String.fromCharCode.apply(String,e.
slice(n,n+t));return r}function qx(e){for(var t=[],r=0;r<e.length;r++)t[r]=e.charCodeAt(r);return t}function P(e,t){if(typeof t=="string")return e.
namespaceURI===C.HTML&&e.localName===t;var r=t[e.namespaceURI];return r&&r[e.localName]}function W0(e){return P(e,ac)}function X0(e){if(P(e,
ic))return!0;if(e.namespaceURI===C.MATHML&&e.localName==="annotation-xml"){var t=e.getAttribute("encoding");if(t&&(t=t.toLowerCase()),t==="t\
ext/html"||t==="application/xhtml+xml")return!0}return!1}function Hx(e){return e in U0?U0[e]:e}function $0(e){for(var t=0,r=e.length;t<r;t++)
e[t][0]in P0&&(e[t][0]=P0[e[t][0]])}function Y0(e){for(var t=0,r=e.length;t<r;t++)if(e[t][0]==="definitionurl"){e[t][0]="definitionURL";break}}
function Ni(e){for(var t=0,r=e.length;t<r;t++)e[t][0]in B0&&e[t].push(B0[e[t][0]])}function Q0(e,t){for(var r=0,n=e.length;r<n;r++){var a=e[r][0],
o=e[r][1];t.hasAttribute(a)||t._setAttribute(a,o)}}U.ElementStack=function(){this.elements=[],this.top=null,this.paragraphs=0,this.paragraphScopes=
[]};U.ElementStack.prototype.push=function(e){this.elements.push(e);var t=e.namespaceURI,r=t===C.HTML||this.paragraphs!==0?e.localName:void 0;
if(t===C.HTML&&r==="p")this.paragraphs++,this.paragraphScopes.push(e);else if(this.paragraphs!==0){var n=Lr[t];n&&n[r]&&this.paragraphScopes.
push(e)}this.top=e};U.ElementStack.prototype.pop=function(e){var t=this.elements.pop();this.paragraphs!==0&&t&&t===this.paragraphScopes[this.
paragraphScopes.length-1]&&(this.paragraphScopes.pop(),P(t,"p")&&this.paragraphs--,this.paragraphs===0&&(this.paragraphScopes.length=0)),this.
top=this.elements[this.elements.length-1]};U.ElementStack.prototype.truncate=function(e){if(this.paragraphs!==0){for(var t=this.elements.length-
1;t>=e;t--){var r=this.elements[t];r===this.paragraphScopes[this.paragraphScopes.length-1]&&(this.paragraphScopes.pop(),P(r,"p")&&this.paragraphs--)}
this.paragraphs===0&&(this.paragraphScopes.length=0)}this.elements.length=e,this.top=this.elements[e-1]};U.ElementStack.prototype.popTag=function(e){
for(var t=this.elements.length-1;t>0;t--){var r=this.elements[t];if(P(r,e))break}this.truncate(t)};U.ElementStack.prototype.popElementType=function(e){
for(var t=this.elements.length-1;t>0&&!(this.elements[t]instanceof e);t--);this.truncate(t)};U.ElementStack.prototype.popElement=function(e){
for(var t=this.elements.length-1;t>0&&this.elements[t]!==e;t--);this.truncate(t)};U.ElementStack.prototype.removeElement=function(e){if(this.
top===e)this.pop();else{var t=this.elements.lastIndexOf(e);if(t!==-1){if(this.paragraphs!==0){var r=P(e,"p");if(r||P(e,Lr)){var n=this.paragraphScopes.
lastIndexOf(e);n!==-1&&this.paragraphScopes.splice(n,1),r&&this.paragraphs--,this.paragraphs===0&&(this.paragraphScopes.length=0)}}this.elements.
splice(t,1)}}};U.ElementStack.prototype.clearToContext=function(e){for(var t=this.elements.length-1;t>0&&!P(this.elements[t],e);t--);this.truncate(
t+1)};U.ElementStack.prototype.contains=function(e){return this.inSpecificScope(e,Object.create(null))};U.ElementStack.prototype.inSpecificScope=
function(e,t){for(var r=this.elements.length-1;r>=0;r--){var n=this.elements[r];if(P(n,e))return!0;if(P(n,t))return!1}return!1};U.ElementStack.
prototype.elementInSpecificScope=function(e,t){for(var r=this.elements.length-1;r>=0;r--){var n=this.elements[r];if(n===e)return!0;if(P(n,t))
return!1}return!1};U.ElementStack.prototype.elementTypeInSpecificScope=function(e,t){for(var r=this.elements.length-1;r>=0;r--){var n=this.elements[r];
if(n instanceof e)return!0;if(P(n,t))return!1}return!1};U.ElementStack.prototype.inScope=function(e){return this.inSpecificScope(e,Pe)};U.ElementStack.
prototype.elementInScope=function(e){return this.elementInSpecificScope(e,Pe)};U.ElementStack.prototype.elementTypeInScope=function(e){return this.
elementTypeInSpecificScope(e,Pe)};U.ElementStack.prototype.inButtonScope=function(e){return e==="p"?this.paragraphs!==0&&P(this.paragraphScopes[this.
paragraphScopes.length-1],"p"):this.inSpecificScope(e,Lr)};U.ElementStack.prototype.inListItemScope=function(e){return this.inSpecificScope(
e,Gn)};U.ElementStack.prototype.inTableScope=function(e){return this.inSpecificScope(e,nc)};U.ElementStack.prototype.inSelectScope=function(e){
for(var t=this.elements.length-1;t>=0;t--){var r=this.elements[t];if(r.namespaceURI!==C.HTML)return!1;var n=r.localName;if(n===e)return!0;if(n!==
"optgroup"&&n!=="option")return!1}return!1};U.ElementStack.prototype.generateImpliedEndTags=function(e,t){for(var r=t?tc:ec,n=this.elements.
length-1;n>=0;n--){var a=this.elements[n];if(e&&P(a,e)||!P(this.elements[n],r))break}this.truncate(n+1)};U.ActiveFormattingElements=function(){
this.list=[],this.attrs=[]};U.ActiveFormattingElements.prototype.MARKER={localName:"|"};U.ActiveFormattingElements.prototype.insertMarker=function(){
this.list.push(this.MARKER),this.attrs.push(this.MARKER)};U.ActiveFormattingElements.prototype.push=function(e,t){for(var r=0,n=this.list.length-
1;n>=0&&this.list[n]!==this.MARKER;n--)if(l(e,this.list[n],this.attrs[n])&&(r++,r===3)){this.list.splice(n,1),this.attrs.splice(n,1);break}this.
list.push(e);for(var a=[],o=0;o<t.length;o++)a[o]=t[o];this.attrs.push(a);function l(h,x,g){if(h.localName!==x.localName||h._numattrs!==g.length)
return!1;for(var E=0,T=g.length;E<T;E++){var N=g[E][0],u=g[E][1];if(u===void 0&&(u=""),!h.hasAttribute(N)||h.getAttribute(N)!==u)return!1}return!0}};
U.ActiveFormattingElements.prototype.clearToMarker=function(){for(var e=this.list.length-1;e>=0&&this.list[e]!==this.MARKER;e--);e<0&&(e=0),
this.list.length=e,this.attrs.length=e};U.ActiveFormattingElements.prototype.findElementByTag=function(e){for(var t=this.list.length-1;t>=0;t--){
var r=this.list[t];if(r===this.MARKER)break;if(r.localName===e)return r}return null};U.ActiveFormattingElements.prototype.indexOf=function(e){
return this.list.lastIndexOf(e)};U.ActiveFormattingElements.prototype.remove=function(e){var t=this.list.lastIndexOf(e);t!==-1&&(this.list.splice(
t,1),this.attrs.splice(t,1))};U.ActiveFormattingElements.prototype.replace=function(e,t,r){var n=this.list.lastIndexOf(e);n!==-1&&(this.list[n]=
t,this.attrs[n]=r)};U.ActiveFormattingElements.prototype.insertAfter=function(e,t){var r=this.list.lastIndexOf(e);r!==-1&&(this.list.splice(
r,0,t),this.attrs.splice(r,0,t))};function U(e,t,r){var n=null,a=0,o=0,l=!1,h=!1,x=0,g=[],E="",T=!0,N=0,u=H,Y,I,M="",ve="",B=[],ce="",de="",
j=[],Ce=[],Ze=[],Je=[],Ae=[],mt=null,qr=!1,m=ru,Ue=null,je=[],f=new U.ElementStack,q=new U.ActiveFormattingElements,gt=t!==void 0,Hr=null,Ve=null,
Fr=!0;t&&(Fr=t.ownerDocument._scripting_enabled),r&&r.scripting_enabled===!1&&(Fr=!1);var te=!0,Yn=!1,Rr,Qn,b=[],et=!1,bt=!1,Br={document:function(){
return V},_asDocumentFragment:function(){for(var i=V.createDocumentFragment(),s=V.firstChild;s.hasChildNodes();)i.appendChild(s.firstChild);
return i},pause:function(){N++},resume:function(){N--,this.parse("")},parse:function(i,s,c){var d;return N>0?(E+=i,!0):(x===0?(E&&(i=E+i,E=""),
s&&(i+="\uFFFF",l=!0),n=i,a=i.length,o=0,T&&(T=!1,n.charCodeAt(0)===65279&&(o=1)),x++,d=zi(c),E=n.substring(o,a),x--):(x++,g.push(n,a,o),n=i,
a=i.length,o=0,zi(),d=!1,E=n.substring(o,a),o=g.pop(),a=g.pop(),n=g.pop(),E&&(n=E+n.substring(o),a=n.length,o=0,E=""),x--),d)}},V=new mx(!0,
e);if(V._parser=Br,V._scripting_enabled=Fr,t){if(t.ownerDocument._quirks&&(V._quirks=!0),t.ownerDocument._limitedQuirks&&(V._limitedQuirks=!0),
t.namespaceURI===C.HTML)switch(t.localName){case"title":case"textarea":u=nt;break;case"style":case"xmp":case"iframe":case"noembed":case"nofr\
ames":case"script":case"plaintext":u=ra;break}var Gi=V.createElement("html");V._appendChild(Gi),f.push(Gi),t instanceof $.HTMLTemplateElement&&
je.push(xa),ar();for(var Jt=t;Jt!==null;Jt=Jt.parentElement)if(Jt instanceof $.HTMLFormElement){Ve=Jt;break}}function zi(i){for(var s,c,d,p;o<
a;){if(N>0||i&&i())return!0;switch(typeof u.lookahead){case"undefined":if(s=n.charCodeAt(o++),h&&(h=!1,s===10)){o++;continue}switch(s){case 13:
o<a?n.charCodeAt(o)===10&&o++:h=!0,u(10);break;case 65535:if(l&&o===a){u(Bn);break}default:u(s);break}break;case"number":s=n.charCodeAt(o);var v=u.
lookahead,k=!0;if(v<0&&(k=!1,v=-v),v<a-o)c=k?n.substring(o,o+v):null,p=!1;else if(l)c=k?n.substring(o,a):null,p=!0,s===65535&&o===a-1&&(s=Bn);else
return!0;u(s,c,p);break;case"string":s=n.charCodeAt(o),d=u.lookahead;var F=n.indexOf(d,o);if(F!==-1)c=n.substring(o,F+d.length),p=!1;else{if(!l)
return!0;c=n.substring(o,a),s===65535&&o===a-1&&(s=Bn),p=!0}u(s,c,p);break}}return!1}function Ge(i,s){if(Ae.length<24){for(var c=0;c<Ae.length;c++)
if(Ae[c][0]===i)return}else{if(!mt){mt=new Set;for(var d=0;d<Ae.length;d++)mt.add(Ae[d][0])}if(mt.has(i))return;mt.add(i)}s!==void 0?Ae.push(
[i,s]):Ae.push([i])}function il(){K0.lastIndex=o-1;var i=K0.exec(n);if(!i)throw new Error("should never happen");var s=i[1];if(!s)return!1;var c=i[2],
d=c.length;switch(c[0]){case'"':case"'":c=c.substring(1,d-1),o+=i[0].length-1,u=sa;break;default:u=Fe,o+=i[0].length-1,c=c.substring(0,d-1);
break}return Ge(s,c),!0}function sl(){qr=!1,M="",Ae.length=0,mt=null}function er(){qr=!0,M="",Ae.length=0,mt=null}function ze(){B.length=0}function Zn(){
ce=""}function Jn(){de=""}function Ki(){j.length=0}function It(){Ce.length=0,Ze=null,Je=null}function Pr(){Ze=[]}function tt(){Je=[]}function K(){
Yn=!0}function ol(){return f.top&&f.top.namespaceURI!=="http://www.w3.org/1999/xhtml"}function Te(i){return ve===i}function qt(){if(b.length>
0){var i=pe(b);if(b.length=0,bt&&(bt=!1,i[0]===`
`&&(i=i.substring(1)),i.length===0))return;ae(Qt,i),et=!1}bt=!1}function tr(i){i.lastIndex=o-1;var s=i.exec(n);if(s&&s.index===o-1)return s=
s[0],o+=s.length-1,l&&o===a&&(s=s.slice(0,-1),o--),s;throw new Error("should never happen")}function rr(i){i.lastIndex=o-1;var s=i.exec(n)[0];
return s?(cl(s),o+=s.length-1,!0):!1}function cl(i){b.length>0&&qt(),!(bt&&(bt=!1,i[0]===`
`&&(i=i.substring(1)),i.length===0))&&ae(Qt,i)}function Ke(){if(qr)ae(R,M);else{var i=M;M="",ve=i,ae(he,i,Ae)}}function ll(){if(o===a)return!1;
z0.lastIndex=o;var i=z0.exec(n);if(!i)throw new Error("should never happen");var s=i[2];if(!s)return!1;var c=i[1];return c?(o+=s.length+2,ae(
R,s)):(o+=s.length+1,ve=s,ae(he,s,Ex)),!0}function ul(){qr?ae(R,M,null,!0):ae(he,M,Ae,!0)}function W(){ae(bx,pe(Ce),Ze?pe(Ze):void 0,Je?pe(Je):
void 0)}function O(){qt(),m(Bn),V.modclock=1}var ae=Br.insertToken=function(s,c,d,p){qt();var v=f.top;!v||v.namespaceURI===C.HTML?m(s,c,d,p):
s!==he&&s!==Qt?ls(s,c,d,p):W0(v)&&(s===Qt||s===he&&c!=="mglyph"&&c!=="malignmark")||s===he&&c==="svg"&&v.namespaceURI===C.MATHML&&v.localName===
"annotation-xml"||X0(v)?(Qn=!0,m(s,c,d,p),Qn=!1):ls(s,c,d,p)};function Ie(i){var s=f.top;rt&&P(s,Zt)?jr(function(c){return c.createComment(i)}):
(s instanceof $.HTMLTemplateElement&&(s=s.content),s._appendChild(s.ownerDocument.createComment(i)))}function qe(i){var s=f.top;if(rt&&P(s,Zt))
jr(function(d){return d.createTextNode(i)});else{s instanceof $.HTMLTemplateElement&&(s=s.content);var c=s.lastChild;c&&c.nodeType===yi.TEXT_NODE?
c.appendData(i):s._appendChild(s.ownerDocument.createTextNode(i))}}function nr(i,s,c){var d=Z0.createElement(i,s,null);if(c)for(var p=0,v=c.
length;p<v;p++)d._setAttribute(c[p][0],c[p][1]);return d}var rt=!1;function L(i,s){var c=Ur(function(d){return nr(d,i,s)});return P(c,rc)&&(c.
_form=Ve),c}var Wi=512;function fl(i){var s=0,c;for(c=i;c.parentNode;c=c.parentNode)s++;for(c=i;s>Wi;s--)c=c.parentNode;return c}function Ur(i){
var s,c;return rt&&P(f.top,Zt)?s=jr(i):f.top instanceof $.HTMLTemplateElement?(s=i(f.top.content.ownerDocument),f.top.content._appendChild(s)):
(c=f.top,f.elements.length>Wi&&c.parentNode&&(c=c.parentNode),s=i(c.ownerDocument),c._appendChild(s)),f.push(s),s}function ea(i,s,c){return Ur(
function(d){var p=d._createElementNS(i,c,null);if(s)for(var v=0,k=s.length;v<k;v++){var F=s[v];F.length===2?p._setAttribute(F[0],F[1]):p._setAttributeNS(
F[2],F[0],F[1])}return p})}function Xi(i){for(var s=f.elements.length-1;s>=0;s--)if(f.elements[s]instanceof i)return s;return-1}function jr(i){
var s,c,d=-1,p=-1,v;if(d=Xi($.HTMLTableElement),p=Xi($.HTMLTemplateElement),p>=0&&(d<0||p>d)?s=f.elements[p]:d>=0&&(s=f.elements[d].parentNode,
s?c=f.elements[d]:s=f.elements[d-1]),s||(s=f.elements[0]),s instanceof $.HTMLTemplateElement&&(s=s.content),v=i(s.ownerDocument),v.nodeType===
yi.TEXT_NODE){var k;if(c?k=c.previousSibling:k=s.lastChild,k&&k.nodeType===yi.TEXT_NODE)return k.appendData(v.data),v}return c?s.insertBefore(
v,c):s._appendChild(v),v}function ar(){for(var i=!1,s=f.elements.length-1;s>=0;s--){var c=f.elements[s];if(s===0&&(i=!0,gt&&(c=t)),c.namespaceURI===
C.HTML){var d=c.localName;switch(d){case"select":for(var p=s;p>0;){var v=f.elements[--p];if(v instanceof $.HTMLTemplateElement)break;if(v instanceof
$.HTMLTableElement){m=rn;return}}m=We;return;case"tr":m=or;return;case"tbody":case"tfoot":case"thead":m=Tt;return;case"caption":m=fa;return;case"\
colgroup":m=tn;return;case"table":m=ye;return;case"template":m=je[je.length-1];return;case"body":m=A;return;case"frameset":m=da;return;case"\
html":Hr===null?m=Jr:m=ua;return;default:if(!i){if(d==="head"){m=re;return}if(d==="td"||d==="th"){m=Ht;return}}}}if(i){m=A;return}}}function Vr(i,s){
L(i,s),u=ir,Ue=m,m=en}function xl(i,s){L(i,s),u=nt,Ue=m,m=en}function ta(i,s){return{elt:nr(i,q.list[s].localName,q.attrs[s]),attrs:q.attrs[s]}}
function ge(){if(q.list.length!==0){var i=q.list[q.list.length-1];if(i!==q.MARKER&&f.elements.lastIndexOf(i)===-1){for(var s=q.list.length-2;s>=
0&&(i=q.list[s],!(i===q.MARKER||f.elements.lastIndexOf(i)!==-1));s--);for(s=s+1;s<q.list.length;s++){var c=Ur(function(d){return ta(d,s).elt});
q.list[s]=c}}}}var Gr={localName:"BM"};function dl(i){if(P(f.top,i)&&q.indexOf(f.top)===-1)return f.pop(),!0;for(var s=0;s<8;){s++;var c=q.findElementByTag(
i);if(!c)return!1;var d=f.elements.lastIndexOf(c);if(d===-1)return q.remove(c),!0;if(!f.elementInScope(c))return!0;for(var p=null,v,k=d+1;k<
f.elements.length;k++)if(P(f.elements[k],Lt)){p=f.elements[k],v=k;break}if(p){var F=f.elements[d-1];q.insertAfter(c,Gr);for(var J=p,le=p,we=v,
ke,yt=0;yt++,J=f.elements[--we],J!==c;){if(ke=q.indexOf(J),yt>3&&ke!==-1&&(q.remove(J),ke=-1),ke===-1){f.removeElement(J);continue}var ct=ta(
F.ownerDocument,ke);q.replace(J,ct.elt,ct.attrs),f.elements[we]=ct.elt,J=ct.elt,le===p&&(q.remove(Gr),q.insertAfter(ct.elt,Gr)),J._appendChild(
le),le=J}rt&&P(F,Zt)?jr(function(){return le}):F instanceof $.HTMLTemplateElement?F.content._appendChild(le):fl(F)._appendChild(le);for(var cr=ta(
p.ownerDocument,q.indexOf(c));p.hasChildNodes();)cr.elt._appendChild(p.firstChild);p._appendChild(cr.elt),q.remove(c),q.replace(Gr,cr.elt,cr.
attrs),f.removeElement(c);var ou=f.elements.lastIndexOf(p);f.elements.splice(ou+1,0,cr.elt)}else return f.popElement(c),q.remove(c),!0}return!0}
function hl(){f.pop(),m=Ue}function Et(){delete V._parser,f.truncate(0),V.defaultView&&V.defaultView.dispatchEvent(new $.Event("load",{}))}function w(i,s){
u=s,o--}function H(i){switch(i){case 38:Y=H,u=sr;break;case 60:if(ll())break;u=pl;break;case 0:b.push(i),et=!0;break;case-1:O();break;default:
rr(Mx)||b.push(i);break}}function nt(i){switch(i){case 38:Y=nt,u=sr;break;case 60:u=gl;break;case 0:b.push(65533),et=!0;break;case-1:O();break;default:
b.push(i);break}}function ir(i){switch(i){case 60:u=vl;break;case 0:b.push(65533);break;case-1:O();break;default:rr(G0)||b.push(i);break}}function at(i){
switch(i){case 60:u=yl;break;case 0:b.push(65533);break;case-1:O();break;default:rr(G0)||b.push(i);break}}function ra(i){switch(i){case 0:b.
push(65533);break;case-1:O();break;default:rr(Ox)||b.push(i);break}}function pl(i){switch(i){case 33:u=Zi;break;case 47:u=ml;break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
sl(),w(i,$i);break;case 63:w(i,Xr);break;default:b.push(60),w(i,H);break}}function ml(i){switch(i){case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
er(),w(i,$i);break;case 62:u=H;break;case-1:b.push(60),b.push(47),O();break;default:w(i,Xr);break}}function $i(i){switch(i){case 9:case 10:case 12:case 32:
u=Fe;break;case 47:u=st;break;case 62:u=H,Ke();break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:
M+=String.fromCharCode(i+32);break;case 0:M+="\uFFFD";break;case-1:O();break;default:M+=tr(kx);break}}function gl(i){i===47?(ze(),u=bl):(b.push(
60),w(i,nt))}function bl(i){switch(i){case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
er(),w(i,El);break;default:b.push(60),b.push(47),w(i,nt);break}}function El(i){switch(i){case 9:case 10:case 12:case 32:if(Te(M)){u=Fe;return}
break;case 47:if(Te(M)){u=st;return}break;case 62:if(Te(M)){u=H,Ke();return}break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:
M+=String.fromCharCode(i+32),B.push(i);return;case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
M+=String.fromCharCode(i),B.push(i);return;default:break}b.push(60),b.push(47),kt(b,B),w(i,nt)}function vl(i){i===47?(ze(),u=_l):(b.push(60),
w(i,ir))}function _l(i){switch(i){case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
er(),w(i,Tl);break;default:b.push(60),b.push(47),w(i,ir);break}}function Tl(i){switch(i){case 9:case 10:case 12:case 32:if(Te(M)){u=Fe;return}
break;case 47:if(Te(M)){u=st;return}break;case 62:if(Te(M)){u=H,Ke();return}break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:
M+=String.fromCharCode(i+32),B.push(i);return;case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
M+=String.fromCharCode(i),B.push(i);return;default:break}b.push(60),b.push(47),kt(b,B),w(i,ir)}function yl(i){switch(i){case 47:ze(),u=wl;break;case 33:
u=Sl,b.push(60),b.push(33);break;default:b.push(60),w(i,at);break}}function wl(i){switch(i){case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
er(),w(i,Nl);break;default:b.push(60),b.push(47),w(i,at);break}}function Nl(i){switch(i){case 9:case 10:case 12:case 32:if(Te(M)){u=Fe;return}
break;case 47:if(Te(M)){u=st;return}break;case 62:if(Te(M)){u=H,Ke();return}break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:
M+=String.fromCharCode(i+32),B.push(i);return;case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
M+=String.fromCharCode(i),B.push(i);return;default:break}b.push(60),b.push(47),kt(b,B),w(i,at)}function Sl(i){i===45?(u=Cl,b.push(45)):w(i,at)}
function Cl(i){i===45?(u=Yi,b.push(45)):w(i,at)}function He(i){switch(i){case 45:u=Al,b.push(45);break;case 60:u=na;break;case 0:b.push(65533);
break;case-1:O();break;default:b.push(i);break}}function Al(i){switch(i){case 45:u=Yi,b.push(45);break;case 60:u=na;break;case 0:u=He,b.push(
65533);break;case-1:O();break;default:u=He,b.push(i);break}}function Yi(i){switch(i){case 45:b.push(45);break;case 60:u=na;break;case 62:u=at,
b.push(62);break;case 0:u=He,b.push(65533);break;case-1:O();break;default:u=He,b.push(i);break}}function na(i){switch(i){case 47:ze(),u=kl;break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
ze(),b.push(60),w(i,Ll);break;default:b.push(60),w(i,He);break}}function kl(i){switch(i){case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
er(),w(i,Dl);break;default:b.push(60),b.push(47),w(i,He);break}}function Dl(i){switch(i){case 9:case 10:case 12:case 32:if(Te(M)){u=Fe;return}
break;case 47:if(Te(M)){u=st;return}break;case 62:if(Te(M)){u=H,Ke();return}break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:
M+=String.fromCharCode(i+32),B.push(i);return;case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
M+=String.fromCharCode(i),B.push(i);return;default:break}b.push(60),b.push(47),kt(b,B),w(i,He)}function Ll(i){switch(i){case 9:case 10:case 12:case 32:case 47:case 62:
pe(B)==="script"?u=it:u=He,b.push(i);break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:
B.push(i+32),b.push(i);break;case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
B.push(i),b.push(i);break;default:w(i,He);break}}function it(i){switch(i){case 45:u=Ml,b.push(45);break;case 60:u=aa,b.push(60);break;case 0:
b.push(65533);break;case-1:O();break;default:b.push(i);break}}function Ml(i){switch(i){case 45:u=Ol,b.push(45);break;case 60:u=aa,b.push(60);
break;case 0:u=it,b.push(65533);break;case-1:O();break;default:u=it,b.push(i);break}}function Ol(i){switch(i){case 45:b.push(45);break;case 60:
u=aa,b.push(60);break;case 62:u=at,b.push(62);break;case 0:u=it,b.push(65533);break;case-1:O();break;default:u=it,b.push(i);break}}function aa(i){
i===47?(ze(),u=Il,b.push(47)):w(i,it)}function Il(i){switch(i){case 9:case 10:case 12:case 32:case 47:case 62:pe(B)==="script"?u=He:u=it,b.push(
i);break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:
B.push(i+32),b.push(i);break;case 97:case 98:case 99:case 100:case 101:case 102:case 103:case 104:case 105:case 106:case 107:case 108:case 109:case 110:case 111:case 112:case 113:case 114:case 115:case 116:case 117:case 118:case 119:case 120:case 121:case 122:
B.push(i),b.push(i);break;default:w(i,it);break}}function Fe(i){switch(i){case 9:case 10:case 12:case 32:break;case 47:u=st;break;case 62:u=
H,Ke();break;case-1:O();break;case 61:Zn(),ce+=String.fromCharCode(i),u=ia;break;default:if(il())break;Zn(),w(i,ia);break}}function ia(i){switch(i){case 9:case 10:case 12:case 32:case 47:case 62:case-1:
w(i,ql);break;case 61:u=Qi;break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:
ce+=String.fromCharCode(i+32);break;case 0:ce+="\uFFFD";break;default:ce+=tr(Dx);break}}function ql(i){switch(i){case 9:case 10:case 12:case 32:
break;case 47:Ge(ce),u=st;break;case 61:u=Qi;break;case 62:u=H,Ge(ce),Ke();break;case-1:Ge(ce),O();break;default:Ge(ce),Zn(),w(i,ia);break}}
function Qi(i){switch(i){case 9:case 10:case 12:case 32:break;case 34:Jn(),u=zr;break;case 39:Jn(),u=Kr;break;default:Jn(),w(i,Wr);break}}function zr(i){
switch(i){case 34:Ge(ce,de),u=sa;break;case 38:Y=zr,u=sr;break;case 0:de+="\uFFFD";break;case-1:O();break;case 10:de+=String.fromCharCode(i);
break;default:de+=tr(Sx);break}}function Kr(i){switch(i){case 39:Ge(ce,de),u=sa;break;case 38:Y=Kr,u=sr;break;case 0:de+="\uFFFD";break;case-1:
O();break;case 10:de+=String.fromCharCode(i);break;default:de+=tr(Cx);break}}function Wr(i){switch(i){case 9:case 10:case 12:case 32:Ge(ce,de),
u=Fe;break;case 38:Y=Wr,u=sr;break;case 62:Ge(ce,de),u=H,Ke();break;case 0:de+="\uFFFD";break;case-1:o--,u=H;break;default:de+=tr(Ax);break}}
function sa(i){switch(i){case 9:case 10:case 12:case 32:u=Fe;break;case 47:u=st;break;case 62:u=H,Ke();break;case-1:O();break;default:w(i,Fe);
break}}function st(i){switch(i){case 62:u=H,ul(!0);break;case-1:O();break;default:w(i,Fe);break}}function Xr(i,s,c){var d=s.length;c?o+=d-1:
o+=d;var p=s.substring(0,d-1);p=p.replace(/\u0000/g,"\uFFFD"),p=p.replace(/\u000D\u000A/g,`
`),p=p.replace(/\u000D/g,`
`),ae(Be,p),u=H}Xr.lookahead=">";function Zi(i,s,c){if(s[0]==="-"&&s[1]==="-"){o+=2,Ki(),u=Hl;return}s.toUpperCase()==="DOCTYPE"?(o+=7,u=Vl):
s==="[CDATA["&&ol()?(o+=7,u=la):u=Xr}Zi.lookahead=7;function Hl(i){switch(Ki(),i){case 45:u=Fl;break;case 62:u=H,ae(Be,pe(j));break;default:
w(i,vt);break}}function Fl(i){switch(i){case 45:u=$r;break;case 62:u=H,ae(Be,pe(j));break;case-1:ae(Be,pe(j)),O();break;default:j.push(45),w(
i,vt);break}}function vt(i){switch(i){case 60:j.push(i),u=Rl;break;case 45:u=oa;break;case 0:j.push(65533);break;case-1:ae(Be,pe(j)),O();break;default:
j.push(i);break}}function Rl(i){switch(i){case 33:j.push(i),u=Bl;break;case 60:j.push(i);break;default:w(i,vt);break}}function Bl(i){i===45?
u=Pl:w(i,vt)}function Pl(i){i===45?u=Ul:w(i,oa)}function Ul(i){switch(i){case 62:case-1:w(i,$r);break;default:w(i,$r);break}}function oa(i){
switch(i){case 45:u=$r;break;case-1:ae(Be,pe(j)),O();break;default:j.push(45),w(i,vt);break}}function $r(i){switch(i){case 62:u=H,ae(Be,pe(j));
break;case 33:u=jl;break;case 45:j.push(45);break;case-1:ae(Be,pe(j)),O();break;default:j.push(45),j.push(45),w(i,vt);break}}function jl(i){
switch(i){case 45:j.push(45),j.push(45),j.push(33),u=oa;break;case 62:u=H,ae(Be,pe(j));break;case-1:ae(Be,pe(j)),O();break;default:j.push(45),
j.push(45),j.push(33),w(i,vt);break}}function Vl(i){switch(i){case 9:case 10:case 12:case 32:u=Ji;break;case-1:It(),K(),W(),O();break;default:
w(i,Ji);break}}function Ji(i){switch(i){case 9:case 10:case 12:case 32:break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:
It(),Ce.push(i+32),u=ca;break;case 0:It(),Ce.push(65533),u=ca;break;case 62:It(),K(),u=H,W();break;case-1:It(),K(),W(),O();break;default:It(),
Ce.push(i),u=ca;break}}function ca(i){switch(i){case 9:case 10:case 12:case 32:u=es;break;case 62:u=H,W();break;case 65:case 66:case 67:case 68:case 69:case 70:case 71:case 72:case 73:case 74:case 75:case 76:case 77:case 78:case 79:case 80:case 81:case 82:case 83:case 84:case 85:case 86:case 87:case 88:case 89:case 90:
Ce.push(i+32);break;case 0:Ce.push(65533);break;case-1:K(),W(),O();break;default:Ce.push(i);break}}function es(i,s,c){switch(i){case 9:case 10:case 12:case 32:
o+=1;break;case 62:u=H,o+=1,W();break;case-1:o+=1,K(),W(),O();break;default:s=s.toUpperCase(),s==="PUBLIC"?(o+=6,u=Gl):s==="SYSTEM"?(o+=6,u=
Wl):(K(),u=ot);break}}es.lookahead=6;function Gl(i){switch(i){case 9:case 10:case 12:case 32:u=zl;break;case 34:Pr(),u=ts;break;case 39:Pr(),
u=rs;break;case 62:K(),u=H,W();break;case-1:K(),W(),O();break;default:K(),u=ot;break}}function zl(i){switch(i){case 9:case 10:case 12:case 32:
break;case 34:Pr(),u=ts;break;case 39:Pr(),u=rs;break;case 62:K(),u=H,W();break;case-1:K(),W(),O();break;default:K(),u=ot;break}}function ts(i){
switch(i){case 34:u=ns;break;case 0:Ze.push(65533);break;case 62:K(),u=H,W();break;case-1:K(),W(),O();break;default:Ze.push(i);break}}function rs(i){
switch(i){case 39:u=ns;break;case 0:Ze.push(65533);break;case 62:K(),u=H,W();break;case-1:K(),W(),O();break;default:Ze.push(i);break}}function ns(i){
switch(i){case 9:case 10:case 12:case 32:u=Kl;break;case 62:u=H,W();break;case 34:tt(),u=Yr;break;case 39:tt(),u=Qr;break;case-1:K(),W(),O();
break;default:K(),u=ot;break}}function Kl(i){switch(i){case 9:case 10:case 12:case 32:break;case 62:u=H,W();break;case 34:tt(),u=Yr;break;case 39:
tt(),u=Qr;break;case-1:K(),W(),O();break;default:K(),u=ot;break}}function Wl(i){switch(i){case 9:case 10:case 12:case 32:u=Xl;break;case 34:
tt(),u=Yr;break;case 39:tt(),u=Qr;break;case 62:K(),u=H,W();break;case-1:K(),W(),O();break;default:K(),u=ot;break}}function Xl(i){switch(i){case 9:case 10:case 12:case 32:
break;case 34:tt(),u=Yr;break;case 39:tt(),u=Qr;break;case 62:K(),u=H,W();break;case-1:K(),W(),O();break;default:K(),u=ot;break}}function Yr(i){
switch(i){case 34:u=as;break;case 0:Je.push(65533);break;case 62:K(),u=H,W();break;case-1:K(),W(),O();break;default:Je.push(i);break}}function Qr(i){
switch(i){case 39:u=as;break;case 0:Je.push(65533);break;case 62:K(),u=H,W();break;case-1:K(),W(),O();break;default:Je.push(i);break}}function as(i){
switch(i){case 9:case 10:case 12:case 32:break;case 62:u=H,W();break;case-1:K(),W(),O();break;default:u=ot;break}}function ot(i){switch(i){case 62:
u=H,W();break;case-1:W(),O();break;default:break}}function la(i){switch(i){case 93:u=$l;break;case-1:O();break;case 0:et=!0;default:rr(Lx)||
b.push(i);break}}function $l(i){i===93?u=Yl:(b.push(93),w(i,la))}function Yl(i){switch(i){case 93:b.push(93);break;case 62:qt(),u=H;break;default:
b.push(93),b.push(93),w(i,la);break}}function sr(i){switch(ze(),B.push(38),i){case 9:case 10:case 12:case 32:case 60:case 38:case-1:w(i,_t);
break;case 35:B.push(i),u=Ql;break;default:w(i,is);break}}function is(i){V0.lastIndex=o;var s=V0.exec(n);if(!s)throw new Error("should never\
 happen");var c=s[1];if(!c){u=_t;return}switch(o+=c.length,kt(B,qx(c)),Y){case zr:case Kr:case Wr:if(c[c.length-1]!==";"&&/[=A-Za-z0-9]/.test(
n[o])){u=_t;return}break;default:break}ze();var d=wx[c];typeof d=="number"?B.push(d):kt(B,d),u=_t}is.lookahead=-Nx;function Ql(i){switch(I=0,
i){case 120:case 88:B.push(i),u=Zl;break;default:w(i,Jl);break}}function Zl(i){switch(i){case 48:case 49:case 50:case 51:case 52:case 53:case 54:case 55:case 56:case 57:case 65:case 66:case 67:case 68:case 69:case 70:case 97:case 98:case 99:case 100:case 101:case 102:
w(i,eu);break;default:w(i,_t);break}}function Jl(i){switch(i){case 48:case 49:case 50:case 51:case 52:case 53:case 54:case 55:case 56:case 57:
w(i,tu);break;default:w(i,_t);break}}function eu(i){switch(i){case 65:case 66:case 67:case 68:case 69:case 70:I*=16,I+=i-55;break;case 97:case 98:case 99:case 100:case 101:case 102:
I*=16,I+=i-87;break;case 48:case 49:case 50:case 51:case 52:case 53:case 54:case 55:case 56:case 57:I*=16,I+=i-48;break;case 59:u=Zr;break;default:
w(i,Zr);break}}function tu(i){switch(i){case 48:case 49:case 50:case 51:case 52:case 53:case 54:case 55:case 56:case 57:I*=10,I+=i-48;break;case 59:
u=Zr;break;default:w(i,Zr);break}}function Zr(i){I in j0?I=j0[I]:(I>1114111||I>=55296&&I<57344)&&(I=65533),ze(),I<=65535?B.push(I):(I=I-65536,
B.push(55296+(I>>10)),B.push(56320+(I&1023))),w(i,_t)}function _t(i){switch(Y){case zr:case Kr:case Wr:de+=pe(B);break;default:kt(b,B);break}
w(i,Y)}function ru(i,s,c,d){switch(i){case 1:if(s=s.replace(Dt,""),s.length===0)return;break;case 4:V._appendChild(V.createComment(s));return;case 5:
var p=s,v=c,k=d;V.appendChild(new gx(V,p,v,k)),Yn||p.toLowerCase()!=="html"||vx.test(v)||k&&k.toLowerCase()===_x||k===void 0&&R0.test(v)?V._quirks=
!0:(Tx.test(v)||k!==void 0&&R0.test(v))&&(V._limitedQuirks=!0),m=ss;return}V._quirks=!0,m=ss,m(i,s,c,d)}function ss(i,s,c,d){var p;switch(i){case 1:
if(s=s.replace(Dt,""),s.length===0)return;break;case 5:return;case 4:V._appendChild(V.createComment(s));return;case 2:if(s==="html"){p=nr(V,
s,c),f.push(p),V.appendChild(p),m=Jr;return}break;case 3:switch(s){case"html":case"head":case"body":case"br":break;default:return}}p=nr(V,"h\
tml",null),f.push(p),V.appendChild(p),m=Jr,m(i,s,c,d)}function Jr(i,s,c,d){switch(i){case 1:if(s=s.replace(Dt,""),s.length===0)return;break;case 5:
return;case 4:Ie(s);return;case 2:switch(s){case"html":A(i,s,c,d);return;case"head":var p=L(s,c);Hr=p,m=re;return}break;case 3:switch(s){case"\
html":case"head":case"body":case"br":break;default:return}}Jr(he,"head",null),m(i,s,c,d)}function re(i,s,c,d){switch(i){case 1:var p=s.match(
Dt);if(p&&(qe(p[0]),s=s.substring(p[0].length)),s.length===0)return;break;case 4:Ie(s);return;case 5:return;case 2:switch(s){case"html":A(i,
s,c,d);return;case"meta":case"base":case"basefont":case"bgsound":case"link":L(s,c),f.pop();return;case"title":xl(s,c);return;case"noscript":
if(!Fr){L(s,c),m=os;return}case"noframes":case"style":Vr(s,c);return;case"script":Ur(function(v){var k=nr(v,s,c);return k._parser_inserted=!0,
k._force_async=!1,gt&&(k._already_started=!0),qt(),k}),u=at,Ue=m,m=en;return;case"template":L(s,c),q.insertMarker(),te=!1,m=xa,je.push(m);return;case"\
head":return}break;case 3:switch(s){case"head":f.pop(),m=ua;return;case"body":case"html":case"br":break;case"template":if(!f.contains("templ\
ate"))return;f.generateImpliedEndTags(null,"thorough"),f.popTag("template"),q.clearToMarker(),je.pop(),ar();return;default:return}break}re(R,
"head",null),m(i,s,c,d)}function os(i,s,c,d){switch(i){case 5:return;case 4:re(i,s);return;case 1:var p=s.match(Dt);if(p&&(re(i,p[0]),s=s.substring(
p[0].length)),s.length===0)return;break;case 2:switch(s){case"html":A(i,s,c,d);return;case"basefont":case"bgsound":case"link":case"meta":case"\
noframes":case"style":re(i,s,c);return;case"head":case"noscript":return}break;case 3:switch(s){case"noscript":f.pop(),m=re;return;case"br":break;default:
return}break}os(R,"noscript",null),m(i,s,c,d)}function ua(i,s,c,d){switch(i){case 1:var p=s.match(Dt);if(p&&(qe(p[0]),s=s.substring(p[0].length)),
s.length===0)return;break;case 4:Ie(s);return;case 5:return;case 2:switch(s){case"html":A(i,s,c,d);return;case"body":L(s,c),te=!1,m=A;return;case"\
frameset":L(s,c),m=da;return;case"base":case"basefont":case"bgsound":case"link":case"meta":case"noframes":case"script":case"style":case"temp\
late":case"title":f.push(Hr),re(he,s,c),f.removeElement(Hr);return;case"head":return}break;case 3:switch(s){case"template":return re(i,s,c,d);case"\
body":case"html":case"br":break;default:return}break}ua(he,"body",null),te=!0,m(i,s,c,d)}function A(i,s,c,d){var p,v,k,F;switch(i){case 1:if(et&&
(s=s.replace(Un,""),s.length===0))return;te&&Pn.test(s)&&(te=!1),ge(),qe(s);return;case 5:return;case 4:Ie(s);return;case-1:if(je.length)return xa(
i);Et();return;case 2:switch(s){case"html":if(f.contains("template"))return;Q0(c,f.elements[0]);return;case"base":case"basefont":case"bgsoun\
d":case"link":case"meta":case"noframes":case"script":case"style":case"template":case"title":re(he,s,c);return;case"body":if(p=f.elements[1],
!p||!(p instanceof $.HTMLBodyElement)||f.contains("template"))return;te=!1,Q0(c,p);return;case"frameset":if(!te||(p=f.elements[1],!p||!(p instanceof
$.HTMLBodyElement)))return;for(p.parentNode&&p.parentNode.removeChild(p);!(f.top instanceof $.HTMLHtmlElement);)f.pop();L(s,c),m=da;return;case"\
address":case"article":case"aside":case"blockquote":case"center":case"details":case"dialog":case"dir":case"div":case"dl":case"fieldset":case"\
figcaption":case"figure":case"footer":case"header":case"hgroup":case"main":case"nav":case"ol":case"p":case"section":case"summary":case"ul":f.
inButtonScope("p")&&A(R,"p"),L(s,c);return;case"menu":f.inButtonScope("p")&&A(R,"p"),P(f.top,"menuitem")&&f.pop(),L(s,c);return;case"h1":case"\
h2":case"h3":case"h4":case"h5":case"h6":f.inButtonScope("p")&&A(R,"p"),f.top instanceof $.HTMLHeadingElement&&f.pop(),L(s,c);return;case"pre":case"\
listing":f.inButtonScope("p")&&A(R,"p"),L(s,c),bt=!0,te=!1;return;case"form":if(Ve&&!f.contains("template"))return;f.inButtonScope("p")&&A(R,
"p"),F=L(s,c),f.contains("template")||(Ve=F);return;case"li":for(te=!1,v=f.elements.length-1;v>=0;v--){if(k=f.elements[v],k instanceof $.HTMLLIElement){
A(R,"li");break}if(P(k,Lt)&&!P(k,Si))break}f.inButtonScope("p")&&A(R,"p"),L(s,c);return;case"dd":case"dt":for(te=!1,v=f.elements.length-1;v>=
0;v--){if(k=f.elements[v],P(k,J0)){A(R,k.localName);break}if(P(k,Lt)&&!P(k,Si))break}f.inButtonScope("p")&&A(R,"p"),L(s,c);return;case"plain\
text":f.inButtonScope("p")&&A(R,"p"),L(s,c),u=ra;return;case"button":f.inScope("button")?(A(R,"button"),m(i,s,c,d)):(ge(),L(s,c),te=!1);return;case"\
a":var J=q.findElementByTag("a");J&&(A(R,s),q.remove(J),f.removeElement(J));case"b":case"big":case"code":case"em":case"font":case"i":case"s":case"\
small":case"strike":case"strong":case"tt":case"u":ge(),q.push(L(s,c),c);return;case"nobr":ge(),f.inScope(s)&&(A(R,s),ge()),q.push(L(s,c),c);
return;case"applet":case"marquee":case"object":ge(),L(s,c),q.insertMarker(),te=!1;return;case"table":!V._quirks&&f.inButtonScope("p")&&A(R,"\
p"),L(s,c),te=!1,m=ye;return;case"area":case"br":case"embed":case"img":case"keygen":case"wbr":ge(),L(s,c),f.pop(),te=!1;return;case"input":ge(),
F=L(s,c),f.pop();var le=F.getAttribute("type");(!le||le.toLowerCase()!=="hidden")&&(te=!1);return;case"param":case"source":case"track":L(s,c),
f.pop();return;case"hr":f.inButtonScope("p")&&A(R,"p"),P(f.top,"menuitem")&&f.pop(),L(s,c),f.pop(),te=!1;return;case"image":A(he,"img",c,d);
return;case"textarea":L(s,c),bt=!0,te=!1,u=nt,Ue=m,m=en;return;case"xmp":f.inButtonScope("p")&&A(R,"p"),ge(),te=!1,Vr(s,c);return;case"ifram\
e":te=!1,Vr(s,c);return;case"noembed":Vr(s,c);return;case"select":ge(),L(s,c),te=!1,m===ye||m===fa||m===Tt||m===or||m===Ht?m=rn:m=We;return;case"\
optgroup":case"option":f.top instanceof $.HTMLOptionElement&&A(R,"option"),ge(),L(s,c);return;case"menuitem":P(f.top,"menuitem")&&f.pop(),ge(),
L(s,c);return;case"rb":case"rtc":f.inScope("ruby")&&f.generateImpliedEndTags(),L(s,c);return;case"rp":case"rt":f.inScope("ruby")&&f.generateImpliedEndTags(
"rtc"),L(s,c);return;case"math":ge(),Y0(c),Ni(c),ea(s,c,C.MATHML),d&&f.pop();return;case"svg":ge(),$0(c),Ni(c),ea(s,c,C.SVG),d&&f.pop();return;case"\
caption":case"col":case"colgroup":case"frame":case"head":case"tbody":case"td":case"tfoot":case"th":case"thead":case"tr":return}ge(),L(s,c);return;case 3:
switch(s){case"template":re(R,s,c);return;case"body":if(!f.inScope("body"))return;m=cs;return;case"html":if(!f.inScope("body"))return;m=cs,m(
i,s,c);return;case"address":case"article":case"aside":case"blockquote":case"button":case"center":case"details":case"dialog":case"dir":case"d\
iv":case"dl":case"fieldset":case"figcaption":case"figure":case"footer":case"header":case"hgroup":case"listing":case"main":case"menu":case"na\
v":case"ol":case"pre":case"section":case"summary":case"ul":if(!f.inScope(s))return;f.generateImpliedEndTags(),f.popTag(s);return;case"form":
if(f.contains("template")){if(!f.inScope("form"))return;f.generateImpliedEndTags(),f.popTag("form")}else{var we=Ve;if(Ve=null,!we||!f.elementInScope(
we))return;f.generateImpliedEndTags(),f.removeElement(we)}return;case"p":f.inButtonScope(s)?(f.generateImpliedEndTags(s),f.popTag(s)):(A(he,
s,null),m(i,s,c,d));return;case"li":if(!f.inListItemScope(s))return;f.generateImpliedEndTags(s),f.popTag(s);return;case"dd":case"dt":if(!f.inScope(
s))return;f.generateImpliedEndTags(s),f.popTag(s);return;case"h1":case"h2":case"h3":case"h4":case"h5":case"h6":if(!f.elementTypeInScope($.HTMLHeadingElement))
return;f.generateImpliedEndTags(),f.popElementType($.HTMLHeadingElement);return;case"sarcasm":break;case"a":case"b":case"big":case"code":case"\
em":case"font":case"i":case"nobr":case"s":case"small":case"strike":case"strong":case"tt":case"u":var ke=dl(s);if(ke)return;break;case"applet":case"\
marquee":case"object":if(!f.inScope(s))return;f.generateImpliedEndTags(),f.popTag(s),q.clearToMarker();return;case"br":A(he,s,null);return}for(v=
f.elements.length-1;v>=0;v--)if(k=f.elements[v],P(k,s)){f.generateImpliedEndTags(s),f.popElement(k);break}else if(P(k,Lt))return;return}}function en(i,s,c,d){
switch(i){case 1:qe(s);return;case-1:f.top instanceof $.HTMLScriptElement&&(f.top._already_started=!0),f.pop(),m=Ue,m(i);return;case 3:s==="\
script"?hl():(f.pop(),m=Ue);return;default:return}}function ye(i,s,c,d){function p(k){for(var F=0,J=k.length;F<J;F++)if(k[F][0]==="type")return k[F][1].
toLowerCase();return null}switch(i){case 1:if(Qn){A(i,s,c,d);return}else if(P(f.top,Zt)){Rr=[],Ue=m,m=nu,m(i,s,c,d);return}break;case 4:Ie(s);
return;case 5:return;case 2:switch(s){case"caption":f.clearToContext(jn),q.insertMarker(),L(s,c),m=fa;return;case"colgroup":f.clearToContext(
jn),L(s,c),m=tn;return;case"col":ye(he,"colgroup",null),m(i,s,c,d);return;case"tbody":case"tfoot":case"thead":f.clearToContext(jn),L(s,c),m=
Tt;return;case"td":case"th":case"tr":ye(he,"tbody",null),m(i,s,c,d);return;case"table":if(!f.inTableScope(s))return;ye(R,s),m(i,s,c,d);return;case"\
style":case"script":case"template":re(i,s,c,d);return;case"input":var v=p(c);if(v!=="hidden")break;L(s,c),f.pop();return;case"form":if(Ve||f.
contains("template"))return;Ve=L(s,c),f.popElement(Ve);return}break;case 3:switch(s){case"table":if(!f.inTableScope(s))return;f.popTag(s),ar();
return;case"body":case"caption":case"col":case"colgroup":case"html":case"tbody":case"td":case"tfoot":case"th":case"thead":case"tr":return;case"\
template":re(i,s,c,d);return}break;case-1:A(i,s,c,d);return}rt=!0,A(i,s,c,d),rt=!1}function nu(i,s,c,d){if(i===Qt){if(et&&(s=s.replace(Un,""),
s.length===0))return;Rr.push(s)}else{var p=Rr.join("");Rr.length=0,Pn.test(p)?(rt=!0,A(Qt,p),rt=!1):qe(p),m=Ue,m(i,s,c,d)}}function fa(i,s,c,d){
function p(){return f.inTableScope("caption")?(f.generateImpliedEndTags(),f.popTag("caption"),q.clearToMarker(),m=ye,!0):!1}switch(i){case 2:
switch(s){case"caption":case"col":case"colgroup":case"tbody":case"td":case"tfoot":case"th":case"thead":case"tr":p()&&m(i,s,c,d);return}break;case 3:
switch(s){case"caption":p();return;case"table":p()&&m(i,s,c,d);return;case"body":case"col":case"colgroup":case"html":case"tbody":case"td":case"\
tfoot":case"th":case"thead":case"tr":return}break}A(i,s,c,d)}function tn(i,s,c,d){switch(i){case 1:var p=s.match(Dt);if(p&&(qe(p[0]),s=s.substring(
p[0].length)),s.length===0)return;break;case 4:Ie(s);return;case 5:return;case 2:switch(s){case"html":A(i,s,c,d);return;case"col":L(s,c),f.pop();
return;case"template":re(i,s,c,d);return}break;case 3:switch(s){case"colgroup":if(!P(f.top,"colgroup"))return;f.pop(),m=ye;return;case"col":
return;case"template":re(i,s,c,d);return}break;case-1:A(i,s,c,d);return}P(f.top,"colgroup")&&(tn(R,"colgroup"),m(i,s,c,d))}function Tt(i,s,c,d){
function p(){!f.inTableScope("tbody")&&!f.inTableScope("thead")&&!f.inTableScope("tfoot")||(f.clearToContext(Vn),Tt(R,f.top.localName,null),
m(i,s,c,d))}switch(i){case 2:switch(s){case"tr":f.clearToContext(Vn),L(s,c),m=or;return;case"th":case"td":Tt(he,"tr",null),m(i,s,c,d);return;case"\
caption":case"col":case"colgroup":case"tbody":case"tfoot":case"thead":p();return}break;case 3:switch(s){case"table":p();return;case"tbody":case"\
tfoot":case"thead":f.inTableScope(s)&&(f.clearToContext(Vn),f.pop(),m=ye);return;case"body":case"caption":case"col":case"colgroup":case"html":case"\
td":case"th":case"tr":return}break}ye(i,s,c,d)}function or(i,s,c,d){function p(){return f.inTableScope("tr")?(f.clearToContext(Ci),f.pop(),m=
Tt,!0):!1}switch(i){case 2:switch(s){case"th":case"td":f.clearToContext(Ci),L(s,c),m=Ht,q.insertMarker();return;case"caption":case"col":case"\
colgroup":case"tbody":case"tfoot":case"thead":case"tr":p()&&m(i,s,c,d);return}break;case 3:switch(s){case"tr":p();return;case"table":p()&&m(
i,s,c,d);return;case"tbody":case"tfoot":case"thead":f.inTableScope(s)&&p()&&m(i,s,c,d);return;case"body":case"caption":case"col":case"colgro\
up":case"html":case"td":case"th":return}break}ye(i,s,c,d)}function Ht(i,s,c,d){switch(i){case 2:switch(s){case"caption":case"col":case"colgr\
oup":case"tbody":case"td":case"tfoot":case"th":case"thead":case"tr":f.inTableScope("td")?(Ht(R,"td"),m(i,s,c,d)):f.inTableScope("th")&&(Ht(R,
"th"),m(i,s,c,d));return}break;case 3:switch(s){case"td":case"th":if(!f.inTableScope(s))return;f.generateImpliedEndTags(),f.popTag(s),q.clearToMarker(),
m=or;return;case"body":case"caption":case"col":case"colgroup":case"html":return;case"table":case"tbody":case"tfoot":case"thead":case"tr":if(!f.
inTableScope(s))return;Ht(R,f.inTableScope("td")?"td":"th"),m(i,s,c,d);return}break}A(i,s,c,d)}function We(i,s,c,d){switch(i){case 1:if(et&&
(s=s.replace(Un,""),s.length===0))return;qe(s);return;case 4:Ie(s);return;case 5:return;case-1:A(i,s,c,d);return;case 2:switch(s){case"html":
A(i,s,c,d);return;case"option":f.top instanceof $.HTMLOptionElement&&We(R,s),L(s,c);return;case"optgroup":f.top instanceof $.HTMLOptionElement&&
We(R,"option"),f.top instanceof $.HTMLOptGroupElement&&We(R,s),L(s,c);return;case"select":We(R,s);return;case"input":case"keygen":case"texta\
rea":if(!f.inSelectScope("select"))return;We(R,"select"),m(i,s,c,d);return;case"script":case"template":re(i,s,c,d);return}break;case 3:switch(s){case"\
optgroup":f.top instanceof $.HTMLOptionElement&&f.elements[f.elements.length-2]instanceof $.HTMLOptGroupElement&&We(R,"option"),f.top instanceof
$.HTMLOptGroupElement&&f.pop();return;case"option":f.top instanceof $.HTMLOptionElement&&f.pop();return;case"select":if(!f.inSelectScope(s))
return;f.popTag(s),ar();return;case"template":re(i,s,c,d);return}break}}function rn(i,s,c,d){switch(s){case"caption":case"table":case"tbody":case"\
tfoot":case"thead":case"tr":case"td":case"th":switch(i){case 2:rn(R,"select"),m(i,s,c,d);return;case 3:f.inTableScope(s)&&(rn(R,"select"),m(
i,s,c,d));return}}We(i,s,c,d)}function xa(i,s,c,d){function p(v){m=v,je[je.length-1]=m,m(i,s,c,d)}switch(i){case 1:case 4:case 5:A(i,s,c,d);
return;case-1:f.contains("template")?(f.popTag("template"),q.clearToMarker(),je.pop(),ar(),m(i,s,c,d)):Et();return;case 2:switch(s){case"bas\
e":case"basefont":case"bgsound":case"link":case"meta":case"noframes":case"script":case"style":case"template":case"title":re(i,s,c,d);return;case"\
caption":case"colgroup":case"tbody":case"tfoot":case"thead":p(ye);return;case"col":p(tn);return;case"tr":p(Tt);return;case"td":case"th":p(or);
return}p(A);return;case 3:if(s==="template"){re(i,s,c,d);return}else return}}function cs(i,s,c,d){switch(i){case 1:if(Pn.test(s))break;A(i,s);
return;case 4:f.elements[0]._appendChild(V.createComment(s));return;case 5:return;case-1:Et();return;case 2:if(s==="html"){A(i,s,c,d);return}
break;case 3:if(s==="html"){if(gt)return;m=iu;return}break}m=A,m(i,s,c,d)}function da(i,s,c,d){switch(i){case 1:s=s.replace(wi,""),s.length>
0&&qe(s);return;case 4:Ie(s);return;case 5:return;case-1:Et();return;case 2:switch(s){case"html":A(i,s,c,d);return;case"frameset":L(s,c);return;case"\
frame":L(s,c),f.pop();return;case"noframes":re(i,s,c,d);return}break;case 3:if(s==="frameset"){if(gt&&f.top instanceof $.HTMLHtmlElement)return;
f.pop(),!gt&&!(f.top instanceof $.HTMLFrameSetElement)&&(m=au);return}break}}function au(i,s,c,d){switch(i){case 1:s=s.replace(wi,""),s.length>
0&&qe(s);return;case 4:Ie(s);return;case 5:return;case-1:Et();return;case 2:switch(s){case"html":A(i,s,c,d);return;case"noframes":re(i,s,c,d);
return}break;case 3:if(s==="html"){m=su;return}break}}function iu(i,s,c,d){switch(i){case 1:if(Pn.test(s))break;A(i,s,c,d);return;case 4:V._appendChild(
V.createComment(s));return;case 5:A(i,s,c,d);return;case-1:Et();return;case 2:if(s==="html"){A(i,s,c,d);return}break}m=A,m(i,s,c,d)}function su(i,s,c,d){
switch(i){case 1:s=s.replace(wi,""),s.length>0&&A(i,s,c,d);return;case 4:V._appendChild(V.createComment(s));return;case 5:A(i,s,c,d);return;case-1:
Et();return;case 2:switch(s){case"html":A(i,s,c,d);return;case"noframes":re(i,s,c,d);return}break}}function ls(i,s,c,d){function p(J){for(var le=0,
we=J.length;le<we;le++)switch(J[le][0]){case"color":case"face":case"size":return!0}return!1}var v;switch(i){case 1:te&&Ix.test(s)&&(te=!1),et&&
(s=s.replace(Un,"\uFFFD")),qe(s);return;case 4:Ie(s);return;case 5:return;case 2:switch(s){case"font":if(!p(c))break;case"b":case"big":case"\
blockquote":case"body":case"br":case"center":case"code":case"dd":case"div":case"dl":case"dt":case"em":case"embed":case"h1":case"h2":case"h3":case"\
h4":case"h5":case"h6":case"head":case"hr":case"i":case"img":case"li":case"listing":case"menu":case"meta":case"nobr":case"ol":case"p":case"pr\
e":case"ruby":case"s":case"small":case"span":case"strong":case"strike":case"sub":case"sup":case"table":case"tt":case"u":case"ul":case"var":if(gt)
break;do f.pop(),v=f.top;while(v.namespaceURI!==C.HTML&&!W0(v)&&!X0(v));ae(i,s,c,d);return}v=f.elements.length===1&&gt?t:f.top,v.namespaceURI===
C.MATHML?Y0(c):v.namespaceURI===C.SVG&&(s=Hx(s),$0(c)),Ni(c),ea(s,c,v.namespaceURI),d&&(s==="script"&&(v.namespaceURI,C.SVG),f.pop());return;case 3:
if(v=f.top,s==="script"&&v.namespaceURI===C.SVG&&v.localName==="script")f.pop();else for(var k=f.elements.length-1,F=f.elements[k];;){if(F.localName.
toLowerCase()===s){f.popElement(F);break}if(F=f.elements[--k],F.namespaceURI===C.HTML){m(i,s,c,d);break}}return}}return Br.testTokenizer=function(i,s,c,d){
var p=[];switch(s){case"PCDATA state":u=H;break;case"RCDATA state":u=nt;break;case"RAWTEXT state":u=ir;break;case"PLAINTEXT state":u=ra;break}
if(c&&(ve=c),ae=function(k,F,J,le){switch(qt(),k){case 1:p.length>0&&p[p.length-1][0]==="Character"?p[p.length-1][1]+=F:p.push(["Character",
F]);break;case 4:p.push(["Comment",F]);break;case 5:p.push(["DOCTYPE",F,J===void 0?null:J,le===void 0?null:le,!Yn]);break;case 2:for(var we=Object.
create(null),ke=0;ke<J.length;ke++){var yt=J[ke];yt.length===1?we[yt[0]]="":we[yt[0]]=yt[1]}var ct=["StartTag",F,we];le&&ct.push(!0),p.push(
ct);break;case 3:p.push(["EndTag",F]);break;case-1:break}},!d)this.parse(i,!0);else{for(var v=0;v<i.length;v++)this.parse(i[v]);this.parse("",
!0)}return p},Br}});var Dr=S((Mh,uc)=>{"use strict";uc.exports=lc;var oc=Hn(),cc=Rn(),Fx=zn(),Kn=ne(),Rx=ln();function lc(e){this.contextObject=e}var Bx={xml:{"":!0,
"1.0":!0,"2.0":!0},core:{"":!0,"2.0":!0},html:{"":!0,"1.0":!0,"2.0":!0},xhtml:{"":!0,"1.0":!0,"2.0":!0}};lc.prototype={hasFeature:function(t,r){
var n=Bx[(t||"").toLowerCase()];return n&&n[r||""]||!1},createDocumentType:function(t,r,n){return Rx.isValidQName(t)||Kn.InvalidCharacterError(),
new cc(this.contextObject,t,r,n)},createDocument:function(t,r,n){var a=new oc(!1,null),o;return r?o=a.createElementNS(t,r):o=null,n&&a.appendChild(
n),o&&a.appendChild(o),t===Kn.NAMESPACE.HTML?a._contentType="application/xhtml+xml":t===Kn.NAMESPACE.SVG?a._contentType="image/svg+xml":a._contentType=
"application/xml",a},createHTMLDocument:function(t){var r=new oc(!0,null);r.appendChild(new cc(r,"html"));var n=r.createElement("html");r.appendChild(
n);var a=r.createElement("head");if(n.appendChild(a),t!==void 0){var o=r.createElement("title");a.appendChild(o),o.appendChild(r.createTextNode(
t))}return n.appendChild(r.createElement("body")),r.modclock=1,r},mozSetOutputMutationHandler:function(e,t){e.mutationHandler=t},mozGetInputMutationHandler:function(e){
Kn.nyi()},mozHTMLParser:Fx}});var xc=S((Oh,fc)=>{"use strict";var Px=Tn(),Ux=ja();fc.exports=Ai;function Ai(e,t){this._window=e,this._href=t}Ai.prototype=Object.create(Ux.
prototype,{constructor:{value:Ai},href:{get:function(){return this._href},set:function(e){this.assign(e)}},assign:{value:function(e){var t=new Px(
this._href),r=t.resolve(e);this._href=r}},replace:{value:function(e){this.assign(e)}},reload:{value:function(){this.assign(this.href)}},toString:{
value:function(){return this.href}}})});var hc=S((Ih,dc)=>{"use strict";var jx=Object.create(null,{appCodeName:{value:"Mozilla"},appName:{value:"Netscape"},appVersion:{value:"4.0"},
platform:{value:""},product:{value:"Gecko"},productSub:{value:"20100101"},userAgent:{value:""},vendor:{value:""},vendorSub:{value:""},taintEnabled:{
value:function(){return!1}}});dc.exports=jx});var mc=S((qh,pc)=>{"use strict";var Vx={setTimeout,clearTimeout,setInterval,clearInterval};pc.exports=Vx});var Di=S((Mr,gc)=>{"use strict";var ki=ne();Mr=gc.exports={CSSStyleDeclaration:_n(),CharacterData:yr(),Comment:ii(),DOMImplementation:Dr(),DOMTokenList:wa(),
Document:Hn(),DocumentFragment:oi(),DocumentType:Rn(),Element:Vt(),HTMLParser:zn(),NamedNodeMap:Da(),Node:ue(),NodeList:Ct(),NodeFilter:Cr(),
ProcessingInstruction:li(),Text:ni(),Window:Li()};ki.merge(Mr,on());ki.merge(Mr,_r().elements);ki.merge(Mr,Ei().elements)});var Li=S((Hh,bc)=>{"use strict";var Gx=Dr(),zx=pa(),Kx=xc(),Or=ne();bc.exports=Wn;function Wn(e){this.document=e||new Gx(null).createHTMLDocument(
""),this.document._scripting_enabled=!0,this.document.defaultView=this,this.location=new Kx(this,this.document._address||"about:blank")}Wn.prototype=
Object.create(zx.prototype,{console:{value:console},history:{value:{back:Or.nyi,forward:Or.nyi,go:Or.nyi}},navigator:{value:hc()},window:{get:function(){
return this}},self:{get:function(){return this}},frames:{get:function(){return this}},parent:{get:function(){return this}},top:{get:function(){
return this}},length:{value:0},frameElement:{value:null},opener:{value:null},onload:{get:function(){return this._getEventHandler("load")},set:function(e){
this._setEventHandler("load",e)}},getComputedStyle:{value:function(t){return t.style}}});Or.expose(mc(),Wn);Or.expose(Di(),Wn)});var Tc=S(Mt=>{"use strict";var Ec=Dr(),vc=zn(),Fh=Li(),_c=Di();Mt.createDOMImplementation=function(){return new Ec(null)};Mt.createDocument=
function(e,t){if(e||t){var r=new vc;return r.parse(e||"",!0),r.document()}return new Ec(null).createHTMLDocument("")};Mt.createIncrementalHTMLParser=
function(){var e=new vc;return{write:function(t){t.length>0&&e.parse(t,!1,function(){return!0})},end:function(t){e.parse(t||"",!0,function(){
return!0})},process:function(t){return e.parse("",!1,t)},document:function(){return e.document()}}};Mt.createWindow=function(e,t){var r=Mt.createDocument(
e);return t!==void 0&&(r._address=t),new _c.Window(r)};Mt.impl=_c});var Rc=S((Bh,Fc)=>{"use strict";function Wx(e){for(var t=1;t<arguments.length;t++){var r=arguments[t];for(var n in r)Object.prototype.hasOwnProperty.
call(r,n)&&(e[n]=r[n])}return e}function qi(e,t){return Array(t+1).join(e)}function Nc(e){return e.replace(/^\n*/,"")}function Sc(e){for(var t=e.
length;t>0&&e[t-1]===`
`;)t--;return e.substring(0,t)}function Cc(e){return Sc(Nc(e))}var Xx=["ADDRESS","ARTICLE","ASIDE","AUDIO","BLOCKQUOTE","BODY","CANVAS","CEN\
TER","DD","DIR","DIV","DL","DT","FIELDSET","FIGCAPTION","FIGURE","FOOTER","FORM","FRAMESET","H1","H2","H3","H4","H5","H6","HEADER","HGROUP",
"HR","HTML","ISINDEX","LI","MAIN","MENU","NAV","NOFRAMES","NOSCRIPT","OL","OUTPUT","P","PRE","SECTION","TABLE","TBODY","TD","TFOOT","TH","TH\
EAD","TR","UL"];function Hi(e){return Fi(e,Xx)}var Ac=["AREA","BASE","BR","COL","COMMAND","EMBED","HR","IMG","INPUT","KEYGEN","LINK","META",
"PARAM","SOURCE","TRACK","WBR"];function kc(e){return Fi(e,Ac)}function $x(e){return Lc(e,Ac)}var Dc=["A","TABLE","THEAD","TBODY","TFOOT","T\
H","TD","IFRAME","SCRIPT","AUDIO","VIDEO"];function Yx(e){return Fi(e,Dc)}function Qx(e){return Lc(e,Dc)}function Fi(e,t){return t.indexOf(e.
nodeName)>=0}function Lc(e,t){return e.getElementsByTagName&&t.some(function(r){return e.getElementsByTagName(r).length})}var Zx=[[/\\/g,"\\\\"],
[/\*/g,"\\*"],[/^-/g,"\\-"],[/^\+ /g,"\\+ "],[/^(=+)/g,"\\$1"],[/^(#{1,6}) /g,"\\$1 "],[/`/g,"\\`"],[/^~~~/g,"\\~~~"],[/\[/g,"\\["],[/\]/g,"\
\\]"],[/^>/g,"\\>"],[/_/g,"\\_"],[/^(\d+)\. /g,"$1\\. "]];function Mc(e){return Zx.reduce(function(t,r){return t.replace(r[0],r[1])},e)}var me={};
me.paragraph={filter:"p",replacement:function(e){return`

`+e+`

`}};me.lineBreak={filter:"br",replacement:function(e,t,r){return r.br+`
`}};me.heading={filter:["h1","h2","h3","h4","h5","h6"],replacement:function(e,t,r){var n=Number(t.nodeName.charAt(1));if(r.headingStyle==="s\
etext"&&n<3){var a=qi(n===1?"=":"-",e.length);return`

`+e+`
`+a+`

`}else return`

`+qi("#",n)+" "+e+`

`}};me.blockquote={filter:"blockquote",replacement:function(e){return e=Cc(e).replace(/^/gm,"> "),`

`+e+`

`}};me.list={filter:["ul","ol"],replacement:function(e,t){var r=t.parentNode;return r.nodeName==="LI"&&r.lastElementChild===t?`
`+e:`

`+e+`

`}};me.listItem={filter:"li",replacement:function(e,t,r){var n=r.bulletListMarker+"   ",a=t.parentNode;if(a.nodeName==="OL"){var o=a.getAttribute(
"start"),l=Array.prototype.indexOf.call(a.children,t);n=(o?Number(o)+l:l+1)+".  "}var h=/\n$/.test(e);return e=Cc(e)+(h?`
`:""),e=e.replace(/\n/gm,`
`+" ".repeat(n.length)),n+e+(t.nextSibling?`
`:"")}};me.indentedCodeBlock={filter:function(e,t){return t.codeBlockStyle==="indented"&&e.nodeName==="PRE"&&e.firstChild&&e.firstChild.nodeName===
"CODE"},replacement:function(e,t,r){return`

    `+t.firstChild.textContent.replace(/\n/g,`
    `)+`

`}};me.fencedCodeBlock={filter:function(e,t){return t.codeBlockStyle==="fenced"&&e.nodeName==="PRE"&&e.firstChild&&e.firstChild.nodeName==="\
CODE"},replacement:function(e,t,r){for(var n=t.firstChild.getAttribute("class")||"",a=(n.match(/language-(\S+)/)||[null,""])[1],o=t.firstChild.
textContent,l=r.fence.charAt(0),h=3,x=new RegExp("^"+l+"{3,}","gm"),g;g=x.exec(o);)g[0].length>=h&&(h=g[0].length+1);var E=qi(l,h);return`

`+E+a+`
`+o.replace(/\n$/,"")+`
`+E+`

`}};me.horizontalRule={filter:"hr",replacement:function(e,t,r){return`

`+r.hr+`

`}};me.inlineLink={filter:function(e,t){return t.linkStyle==="inlined"&&e.nodeName==="A"&&e.getAttribute("href")},replacement:function(e,t){
var r=Ri(t.getAttribute("href")),n=Bi(Xn(t.getAttribute("title"))),a=n?' "'+n+'"':"";return"["+e+"]("+r+a+")"}};me.referenceLink={filter:function(e,t){
return t.linkStyle==="referenced"&&e.nodeName==="A"&&e.getAttribute("href")},replacement:function(e,t,r){var n=Ri(t.getAttribute("href")),a=Xn(
t.getAttribute("title"));a&&(a=' "'+Bi(a)+'"');var o,l;switch(r.linkReferenceStyle){case"collapsed":o="["+e+"][]",l="["+e+"]: "+n+a;break;case"\
shortcut":o="["+e+"]",l="["+e+"]: "+n+a;break;default:var h=this.references.length+1;o="["+e+"]["+h+"]",l="["+h+"]: "+n+a}return this.references.
push(l),o},references:[],append:function(e){var t="";return this.references.length&&(t=`

`+this.references.join(`
`)+`

`,this.references=[]),t}};me.emphasis={filter:["em","i"],replacement:function(e,t,r){return e.trim()?r.emDelimiter+e+r.emDelimiter:""}};me.strong=
{filter:["strong","b"],replacement:function(e,t,r){return e.trim()?r.strongDelimiter+e+r.strongDelimiter:""}};me.code={filter:function(e){var t=e.
previousSibling||e.nextSibling,r=e.parentNode.nodeName==="PRE"&&!t;return e.nodeName==="CODE"&&!r},replacement:function(e){if(!e)return"";e=
e.replace(/\r?\n|\r/g," ");for(var t=/^`|^ .*?[^ ].* $|`$/.test(e)?" ":"",r="`",n=e.match(/`+/gm)||[];n.indexOf(r)!==-1;)r=r+"`";return r+t+
e+t+r}};me.image={filter:"img",replacement:function(e,t){var r=Mc(Xn(t.getAttribute("alt"))),n=Ri(t.getAttribute("src")||""),a=Xn(t.getAttribute(
"title")),o=a?' "'+Bi(a)+'"':"";return n?"!["+r+"]("+n+o+")":""}};function Xn(e){return e?e.replace(/(\n+\s*)+/g,`
`):""}function Ri(e){var t=e.replace(/([<>()])/g,"\\$1");return t.indexOf(" ")>=0?"<"+t+">":t}function Bi(e){return e.replace(/"/g,'\\"')}function Oc(e){
this.options=e,this._keep=[],this._remove=[],this.blankRule={replacement:e.blankReplacement},this.keepReplacement=e.keepReplacement,this.defaultRule=
{replacement:e.defaultReplacement},this.array=[];for(var t in e.rules)this.array.push(e.rules[t])}Oc.prototype={add:function(e,t){this.array.
unshift(t)},keep:function(e){this._keep.unshift({filter:e,replacement:this.keepReplacement})},remove:function(e){this._remove.unshift({filter:e,
replacement:function(){return""}})},forNode:function(e){if(e.isBlank)return this.blankRule;var t;return(t=Mi(this.array,e,this.options))||(t=
Mi(this._keep,e,this.options))||(t=Mi(this._remove,e,this.options))?t:this.defaultRule},forEach:function(e){for(var t=0;t<this.array.length;t++)
e(this.array[t],t)}};function Mi(e,t,r){for(var n=0;n<e.length;n++){var a=e[n];if(Jx(a,t,r))return a}}function Jx(e,t,r){var n=e.filter;if(typeof n==
"string"){if(n===t.nodeName.toLowerCase())return!0}else if(Array.isArray(n)){if(n.indexOf(t.nodeName.toLowerCase())>-1)return!0}else if(typeof n==
"function"){if(n.call(e,t,r))return!0}else throw new TypeError("`filter` needs to be a string, array, or function")}function ed(e){var t=e.element,
r=e.isBlock,n=e.isVoid,a=e.isPre||function(T){return T.nodeName==="PRE"};if(!(!t.firstChild||a(t))){for(var o=null,l=!1,h=null,x=yc(h,t,a);x!==
t;){if(x.nodeType===3||x.nodeType===4){var g=x.data.replace(/[ \r\n\t]+/g," ");if((!o||/ $/.test(o.data))&&!l&&g[0]===" "&&(g=g.substr(1)),!g){
x=Oi(x);continue}x.data=g,o=x}else if(x.nodeType===1)r(x)||x.nodeName==="BR"?(o&&(o.data=o.data.replace(/ $/,"")),o=null,l=!1):n(x)||a(x)?(o=
null,l=!0):o&&(l=!1);else{x=Oi(x);continue}var E=yc(h,x,a);h=x,x=E}o&&(o.data=o.data.replace(/ $/,""),o.data||Oi(o))}}function Oi(e){var t=e.
nextSibling||e.parentNode;return e.parentNode.removeChild(e),t}function yc(e,t,r){return e&&e.parentNode===t||r(t)?t.nextSibling||t.parentNode:
t.firstChild||t.nextSibling||t.parentNode}var Ic=typeof window<"u"?window:{};function td(){var e=Ic.DOMParser,t=!1;try{new e().parseFromString(
"","text/html")&&(t=!0)}catch{}return t}function rd(){var e=function(){};{var t=Tc();e.prototype.parseFromString=function(r){return t.createDocument(
r)}}return e}var nd=td()?Ic.DOMParser:rd();function ad(e,t){var r;if(typeof e=="string"){var n=id().parseFromString('<x-turndown id="turndow\
n-root">'+e+"</x-turndown>","text/html");r=n.getElementById("turndown-root")}else r=e.cloneNode(!0);return ed({element:r,isBlock:Hi,isVoid:kc,
isPre:t.preformattedCode?sd:null}),r}var Ii;function id(){return Ii=Ii||new nd,Ii}function sd(e){return e.nodeName==="PRE"||e.nodeName==="CO\
DE"}function od(e,t){return e.isBlock=Hi(e),e.isCode=e.nodeName==="CODE"||e.parentNode.isCode,e.isBlank=cd(e),e.flankingWhitespace=ld(e,t),e}
function cd(e){return!kc(e)&&!Yx(e)&&/^\s*$/i.test(e.textContent)&&!$x(e)&&!Qx(e)}function ld(e,t){if(e.isBlock||t.preformattedCode&&e.isCode)
return{leading:"",trailing:""};var r=ud(e.textContent);return r.leadingAscii&&wc("left",e,t)&&(r.leading=r.leadingNonAscii),r.trailingAscii&&
wc("right",e,t)&&(r.trailing=r.trailingNonAscii),{leading:r.leading,trailing:r.trailing}}function ud(e){var t=e.match(/^(([ \t\r\n]*)(\s*))(?:(?=\S)[\s\S]*\S)?((\s*?)([ \t\r\n]*))$/);
return{leading:t[1],leadingAscii:t[2],leadingNonAscii:t[3],trailing:t[4],trailingNonAscii:t[5],trailingAscii:t[6]}}function wc(e,t,r){var n,
a,o;return e==="left"?(n=t.previousSibling,a=/ $/):(n=t.nextSibling,a=/^ /),n&&(n.nodeType===3?o=a.test(n.nodeValue):r.preformattedCode&&n.nodeName===
"CODE"?o=!1:n.nodeType===1&&!Hi(n)&&(o=a.test(n.textContent))),o}var fd=Array.prototype.reduce;function $n(e){if(!(this instanceof $n))return new $n(
e);var t={rules:me,headingStyle:"setext",hr:"* * *",bulletListMarker:"*",codeBlockStyle:"indented",fence:"```",emDelimiter:"_",strongDelimiter:"\
**",linkStyle:"inlined",linkReferenceStyle:"full",br:"  ",preformattedCode:!1,blankReplacement:function(r,n){return n.isBlock?`

`:""},keepReplacement:function(r,n){return n.isBlock?`

`+n.outerHTML+`

`:n.outerHTML},defaultReplacement:function(r,n){return n.isBlock?`

`+r+`

`:r}};this.options=Wx({},t,e),this.rules=new Oc(this.options)}$n.prototype={turndown:function(e){if(!hd(e))throw new TypeError(e+" is not a \
string, or an element/document/fragment node.");if(e==="")return"";var t=qc.call(this,new ad(e,this.options));return xd.call(this,t)},use:function(e){
if(Array.isArray(e))for(var t=0;t<e.length;t++)this.use(e[t]);else if(typeof e=="function")e(this);else throw new TypeError("plugin must be \
a Function or an Array of Functions");return this},addRule:function(e,t){return this.rules.add(e,t),this},keep:function(e){return this.rules.
keep(e),this},remove:function(e){return this.rules.remove(e),this},escape:function(e){return Mc(e)}};function qc(e){var t=this;return fd.call(
e.childNodes,function(r,n){n=new od(n,t.options);var a="";return n.nodeType===3?a=n.isCode?n.nodeValue:t.escape(n.nodeValue):n.nodeType===1&&
(a=dd.call(t,n)),Hc(r,a),r},[])}function xd(e){var t=this;return this.rules.forEach(function(r){typeof r.append=="function"&&Hc(e,r.append(t.
options))}),e.join("").replace(/^[\t\r\n]+/,"").replace(/[\t\r\n\s]+$/,"")}function dd(e){var t=this.rules.forNode(e),r=qc.call(this,e).join(
""),n=e.flankingWhitespace;return(n.leading||n.trailing)&&(r=r.trim()),n.leading+t.replacement(r,e,this.options)+n.trailing}function Hc(e,t){
var r=e.pop()||"",n=Sc(r),a=Nc(t),o=Math.max(r.length-n.length,t.length-a.length),l=`

`.substring(0,o);n&&e.push(n),l&&e.push(l),a&&e.push(a)}function hd(e){return e!=null&&(typeof e=="string"||e.nodeType&&(e.nodeType===1||e.nodeType===
9||e.nodeType===11))}Fc.exports=$n});var tl=S(Ot=>{"use strict";Object.defineProperty(Ot,"__esModule",{value:!0});var Bc=/highlight-(?:text|source)-([a-z0-9]+)/;function Vc(e){e.
addRule("highlightedCodeBlock",{filter:function(t){var r=t.firstChild;return t.nodeName==="DIV"&&Bc.test(t.className)&&r&&r.nodeName==="PRE"},
replacement:function(t,r,n){var a=r.className||"",o=(a.match(Bc)||[null,""])[1];return`

`+n.fence+o+`
`+r.firstChild.textContent+`
`+n.fence+`

`}})}function Gc(e){e.addRule("strikethrough",{filter:["del","s","strike"],replacement:function(t){return"~~"+t+"~~"}})}var pd=Array.prototype.
indexOf,md=Array.prototype.every,pt={},gd={left:":---",right:"---:",center:":---:"},Ui=null,zc=null,Pc=new WeakMap;function bd(e){return e?(e.
getAttribute("align")||e.style.textAlign||"").toLowerCase():""}function Kc(e){return e?gd[e]:"---"}function Wc(e,t){for(var r={left:0,right:0,
center:0,"":0},n="",a=e.rows,o=0;o<a.length;++o){var l=a[o];if(t<l.childNodes.length){var h=bd(l.childNodes[t]);++r[h],r[h]>r[n]&&(n=h)}}return n}
pt.tableCell={filter:["th","td"],replacement:function(e,t){return Vi(Qc(t))?e:Xc(e,t)}};pt.tableRow={filter:"tr",replacement:function(e,t){let r=Qc(
t);if(Vi(r))return e;var n="";if(Ed(t)){let l=Zc(r);for(var a=0;a<l;a++){let h=a<t.childNodes.length?t.childNodes[a]:null;var o=Kc(Wc(r,a));
n+=Xc(o,h,a)}}return`
`+e+(n?`
`+n:"")}};pt.table={filter:function(e,t){return e.nodeName==="TABLE"},replacement:function(e,t){if(Yc(t,zc)){let h=t.outerHTML,x=Sd(t);return x===
null||!x.classList.contains("joplin-table-wrapper")?`

<div class="joplin-table-wrapper">${h}</div>

`:h}else{if(Vi(t))return e;e=e.replace(/\n+/g,`
`);var r=e.trim().split(`
`);r.length>=2&&(r=r[1]);var n=/\| :?---/.test(r),a=Zc(t),o="";if(a&&!n){o="|"+"     |".repeat(a)+`
|`;for(var l=0;l<a;++l)o+=" "+Kc(Wc(t,l))+" |"}let h=t.querySelector?t.querySelector("caption"):t.caption,x=h&&h.textContent||"",g=x?`${x}

`:"",E=`${o}${e}`.trimStart();return`

${g}${E}

`}}};pt.tableCaption={filter:["caption"],replacement:()=>""};pt.tableColgroup={filter:["colgroup","col"],replacement:()=>""};pt.tableSection=
{filter:["thead","tbody","tfoot"],replacement:function(e){return e}};function Ed(e){var t=e.parentNode;return t.nodeName==="THEAD"||t.firstChild===
e&&(t.nodeName==="TABLE"||vd(t))&&md.call(e.childNodes,function(r){return r.nodeName==="TH"})}function vd(e){var t=e.previousSibling;return e.
nodeName==="TBODY"&&(!t||t.nodeName==="THEAD"&&/^\s*$/i.test(t.textContent))}function Xc(e,t=null,r=null){r===null&&(r=pd.call(t.parentNode.
childNodes,t));var n=" ";r===0&&(n="| ");let a=e.trim().replace(/\n\r/g,"<br>").replace(/\n/g,"<br>");for(a=a.replace(/\|+/g,"\\|");a.length<
3;)a+=" ";return t&&(a=Cd(a,t," ")),n+a+" |"}function $c(e){if(!e.childNodes)return!1;for(let t=0;t<e.childNodes.length;t++){let r=e.childNodes[t];
if(r.nodeName==="TABLE"||$c(r))return!0}return!1}var ji=(e,t)=>{if(!e.childNodes)return!1;for(let r=0;r<e.childNodes.length;r++){let n=e.childNodes[r];
if(t==="code"&&Ui&&Ui(n)||t.includes(n.nodeName)||ji(n,t))return!0}return!1},_d=["background-color","background","border-color","border","bo\
rder-top","border-right","border-bottom","border-left","border-style","border-width","padding","padding-top","padding-right","padding-bottom",
"padding-left","float","margin-left","margin-right"],Uc=["bgcolor","bordercolor","background"],Td=e=>{if(!e||!e.getAttribute)return!1;let t=e.
getAttribute("style");if(!t)return!1;let r=t.split(";").map(n=>n.split(":")[0].trim().toLowerCase()).filter(n=>n.length>0);for(let n=0;n<r.length;n++)
if(_d.includes(r[n]))return!0;return!1},jc=(e,t)=>{if(!e||!e.getAttribute)return!1;let r=e.getAttribute(t);if(r===null)return!1;let n=`${r}`.
trim().toLowerCase();return!(!n||n==="0"||n==="0px")},yd=e=>{if(!e||!e.getAttribute)return!1;for(let t=0;t<Uc.length;t++){let r=e.getAttribute(
Uc[t]);if(r!==null&&`${r}`.trim()!=="")return!0}return!!(e.nodeName==="TABLE"&&(jc(e,"cellpadding")||jc(e,"cellspacing")))},Pi=e=>Td(e)||yd(
e),wd=e=>{if(Pi(e))return!0;let t=e.rows;if(!t)return!1;for(let r=0;r<t.length;r++){let n=t[r];if(Pi(n))return!0;for(let a=0;a<n.childNodes.
length;a++){let o=n.childNodes[a];if((o.nodeName==="TD"||o.nodeName==="TH")&&Pi(o))return!0}}return!1},Yc=(e,t)=>{let r=["UL","OL","H1","H2",
"H3","H4","H5","H6","HR","BLOCKQUOTE"];return t.preserveNestedTables&&r.push("TABLE"),ji(e,"code")||ji(e,r)||t.preserveTableStyles&&wd(e)};function Vi(e){
let t=Pc.get(e);if(t!==void 0)return t;let r=Nd(e);return Pc.set(e,r),r}function Nd(e){return!!(!e||!e.rows||e.rows.length===1&&e.rows[0].childNodes.
length<=1||$c(e))}function Sd(e){let t=e.parentNode;for(;t.nodeName!=="DIV";)if(t=t.parentNode,!t)return null;return t}function Qc(e){let t=e.
parentNode;for(;t.nodeName!=="TABLE";)if(t=t.parentNode,!t)return null;return t}function Cd(e,t,r){let n=t.getAttribute("colspan")||1;for(let a=1;a<
n;a++)e+=" | "+r.repeat(3);return e}function Zc(e){let t=0,r=e.rows;for(let n=0;n<r.length;n++){let o=r[n].childNodes.length;o>t&&(t=o)}return t}
function Jc(e){Ui=e.isCodeBlock,zc=e.options,e.keep(function(r){return!!(r.nodeName==="TABLE"&&Yc(r,e.options))});for(var t in pt)e.addRule(
t,pt[t])}function el(e){e.addRule("taskListItems",{filter:function(t){let r=t.parentNode,n=r.parentNode,a=!!n&&n.nodeName==="LI";return(t.type===
"checkbox"||t.getAttribute("role")==="checkbox")&&(r.nodeName==="LI"||r.nodeName==="LABEL"&&a||r.nodeName==="SPAN"&&a)},replacement:function(t,r){
return((r.nodeName==="INPUT"?r.checked:r.getAttribute("aria-checked")==="true")?"[x]":"[ ]")+" "}})}function Ad(e){e.use([Vc,Gc,Jc,el])}Ot.gfm=
Ad;Ot.highlightedCodeBlock=Vc;Ot.strikethrough=Gc;Ot.tables=Jc;Ot.taskListItems=el});var rl=fs(Rc(),1),nl=fs(tl(),1);import{assertNever as kd}from"./vendor/dsh-util-values.mjs";var Ir=new rl.default({headingStyle:"atx",codeBlockStyle:"\
fenced",bulletListMarker:"-"});Ir.use(nl.gfm);Ir.addRule("removeNonVisibleContent",{filter(e){return["SCRIPT","STYLE","NOSCRIPT","TEMPLATE",
"IFRAME","OBJECT","EMBED"].includes(e.nodeName)||e.hasAttribute("hidden")||e.getAttribute("aria-hidden")?.toLowerCase()==="true"||e.nodeName===
"INPUT"&&e.getAttribute("type")?.toLowerCase()==="hidden"?!0:(e.getAttribute("style")?.split(";")??[]).some(t=>{let r=t.indexOf(":");if(r===
-1)return!1;let n=t.slice(0,r).trim().toLowerCase(),a=t.slice(r+1).trim().toLowerCase().replace(/\s*!important\s*$/u,"");return n==="display"&&
a==="none"||n==="visibility"&&(a==="hidden"||a==="collapse")})},replacement(){return""}});function al(e,t){return`${t===0?"| ":" "}${e.trim().
replace(/\n\r/g,"<br>").replace(/\n/g,"<br>").replace(/\|+/g,"\\|").padEnd(3," ")} |`}function Dd(e){let t=Array.from(e.cells),r=e.parentElement,
n=r.parentElement;return(r.nodeName==="THEAD"||n.rows[0]===e)&&t.every(a=>a.nodeName==="TH")}function Ld(e){let t=(e.getAttribute("align")||
e.style.textAlign||"").toLowerCase();return t==="left"?":---":t==="right"?"---:":t==="center"?":---:":"---"}Ir.addRule("tableCellWithoutSpan\
Expansion",{filter:["th","td"],replacement(e,t){let r=t,n=r.parentNode;return al(e,Array.prototype.indexOf.call(n.childNodes,r))}});Ir.addRule(
"tableRowWithoutSpanExpansion",{filter:"tr",replacement(e,t){let r=t,n=Dd(r)?Array.from(r.cells,(a,o)=>al(Ld(a),o)).join(""):"";return`
${e}${n.length>0?`
${n}`:""}`}});var Md=512,Od=new Set(["area","base","br","col","embed","hr","img","input","link","meta","param","source","track","wbr"]),Id=new Set(
["script","style","noscript"]);function qd(e){return e===void 0||e===">"||e==="/"||/\s/.test(e)}function Hd(e,t,r){let n=`</${t}`,a=e.indexOf(
n,r);for(;a!==-1&&!qd(e[a+n.length]);)a=e.indexOf(n,a+n.length);return a}function Fd(e){let t=e.toLowerCase(),r=[],n=0,a=!1;for(;n<e.length;){
let o=e.indexOf("<",n);if(a){let T=e.indexOf("-->",n);if(T!==-1&&(o===-1||T<o)){a=!1,n=T+3;continue}}if(o===-1)break;if(!a&&e.startsWith("<!\
--",o)){a=!0,n=o+4;continue}let l=o+1,h=e[l]==="/";h&&(l+=1);let x=l;for(;/[a-zA-Z0-9-]/.test(e[l]??"");)l+=1;if(l===x||!/[a-zA-Z]/.test(e.charAt(
x))){n=o+1;continue}let g=t.slice(x,l),E;for(;l<e.length;){let T=e[l];if(l+=1,E!==void 0)T===E&&(E=void 0);else if(T==='"'||T==="'")E=T;else if(T===
">")break}if(e[l-1]!==">")break;if(h)!a&&r.at(-1)===g&&r.pop();else{let T=l-2;for(;/\s/.test(e.charAt(T));)T-=1;if(!Od.has(g)&&e[T]!=="/"){if(r.
push(g),r.length>Md)return!0;if(!a&&Id.has(g)){let N=Hd(t,g,l);if(N===-1)break;n=N;continue}}}n=l}return!1}function jh(e,t){let r=e.content.
slice(0,t),n=r.length!==e.content.length;switch(e.kind){case"html":if(Fd(r))return{text:"[HTML content omitted: unable to convert safely.]",
sourceTruncated:n};try{return{text:Ir.turndown(r),sourceTruncated:n}}catch{return{text:"[HTML content omitted: unable to convert safely.]",sourceTruncated:n}}case"\
text":return{text:r,sourceTruncated:n};default:return kd(e,"unhandled web fetch body kind")}}export{jh as renderBody};
