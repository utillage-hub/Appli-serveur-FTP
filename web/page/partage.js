(function(){
'use strict';
var d=document,$=function(i){return d.getElementById(i)},B='caisse-partage-1|',utf=function(s){return nacl.util.decodeUTF8(s)},A='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';
nacl.util={decodeUTF8:function(s){var u=unescape(encodeURIComponent(s)),b=new Uint8Array(u.length),i;for(i=0;i<u.length;i++)b[i]=u.charCodeAt(i);return b},encodeUTF8:function(b){var s='',i;for(i=0;i<b.length;i+=8192)s+=String.fromCharCode.apply(null,b.subarray(i,i+8192));return decodeURIComponent(escape(s))}};
function b64(b,n){n=n||b.length;var s='',i,r,v;for(i=0;i<n;i+=3){r=n-i;v=b[i]<<16|(r>1?b[i+1]<<8:0)|(r>2?b[i+2]:0);s+=A[v>>18]+A[v>>12&63];if(r>1)s+=A[v>>6&63];if(r>2)s+=A[v&63]}return s}
function de(s){var r=[],v=0,n=0,i;for(i=0;i<s.length;i++){v=(v<<6|A.indexOf(s[i]))&0xffffff;n+=6;if(n>=8){n-=8;r.push(v>>n&255)}}return new Uint8Array(r)}
function joint(a,b){var r=new Uint8Array(a.length+b.length);r.set(a);r.set(b,a.length);return r}
// HMAC-SHA-512, blocs de 128 octets
function hmac(k,t){if(k.length>128)k=nacl.hash(k);var i=new Uint8Array(128),o=new Uint8Array(128),j;for(j=0;j<128;j++){i[j]=(k[j]||0)^54;o[j]=(k[j]||0)^92}return nacl.hash(joint(o,nacl.hash(joint(i,utf(t)))))}
var id='',signe,boite,renf=false,ecr=true,fini=false,n=Date.now(),memo=null;
function cles(s){signe=hmac(s,B+'signe|'+id).slice(0,32);boite=hmac(s,B+'boite|'+id).slice(0,32)}
function chiffres(){var h=hmac(boite,B+'chiffres'),v=0,i;for(i=0;i<6;i++)v=v*256+h[i];v=String(v%1000000);while(v.length<6)v='0'+v;return v}
function nouvelId(){id=b64(nacl.randomBytes(12))}
function garder(o){try{if(o)sessionStorage.setItem('partage',JSON.stringify(o));else sessionStorage.removeItem('partage')}catch(e){}}
function etat(t,c){$('e').textContent=t;$('e').className=c||''}
function voir(q){['sCode','sQr','sAtt','sOk'].forEach(function(s){$(s).hidden=s!==q})}
function envoi(m,ch,corps,type,suivi){return new Promise(function(ok,ko){var x=new XMLHttpRequest(),k=++n;x.open(m,ch);if(signe&&ch!=='/entrer'&&ch!=='/accueil'){x.setRequestHeader('X-I',id);x.setRequestHeader('X-N',String(k));x.setRequestHeader('X-S',b64(hmac(signe,m+'\n'+ch+'\n'+k),32))}
if(type)x.responseType=type;x.timeout=ch.indexOf('/depot/')===0?120000:8000;if(suivi)x.upload.onprogress=suivi;x.onload=function(){ok(x)};x.onerror=x.ontimeout=function(){ko(new Error('reseau'))};x.send(corps||null)})}
function texteDe(b){return nacl.util.encodeUTF8(new Uint8Array(b))}
function ouvre(x){var b=new Uint8Array(x.response),j=(x.getResponseHeader('Content-Type')||'').indexOf('json')>=0;if(!j){b=nacl.secretbox.open(b.subarray(24),b.subarray(0,24),boite);if(!b)throw new Error('abime')}return JSON.parse(texteDe(b))}
function ferme(b){var k=nacl.randomBytes(24);return joint(k,nacl.secretbox(b,k,boite))}
function nom(){var u=navigator.userAgent,s=/iPhone/.test(u)?'iPhone':/iPad/.test(u)?'iPad':/Android/.test(u)?'Téléphone Android':/Windows/.test(u)?'PC Windows':/Mac/.test(u)?'Mac':/Linux/.test(u)?'PC Linux':'Appareil',v=/Edg/.test(u)?'Edge':/Firefox/.test(u)?'Firefox':/Chrome/.test(u)?'Chrome':/Safari/.test(u)?'Safari':'';return s+(v?' ('+v+')':'')}
function entrer(porte,s){return envoi('POST','/entrer',JSON.stringify({i:id,m:porte,p:b64(hmac(porte==='r'?signe:s,porte==='r'?'retour':B+'entrer|'+id),32),nom:nom()})).then(function(x){var r=JSON.parse(x.responseText);renf=r.renforce;return r.etat})}
function dedans(porte,s){if(!renf)garder({i:id,s:b64(signe)+'.'+b64(boite)});else garder(null);lire()}

// ---- entrer ----
function depart(){
 var h=location.hash,m=/^#p=([A-Za-z0-9_-]{43})$/.exec(h);if(h)try{history.replaceState(null,'',location.pathname)}catch(e){}   // le secret ne reste pas dans la barre d'adresse
 try{memo=JSON.parse(sessionStorage.getItem('partage'))}catch(e){memo=null}
 envoi('GET','/accueil').then(function(x){renf=JSON.parse(x.responseText).renforce;
  if(memo&&memo.i&&!m){id=memo.i;signe=de(memo.s.split('.')[0]);boite=de(memo.s.split('.')[1]);return entrer('r').then(function(e){if(e==='ok'||e==='attente')lire();else{garder(null);signe=null;demander()}})}
  if(m){nouvelId();var s=de(m[1]);cles(s);return entrer('q',s).then(function(e){if(e==='ok'||e==='attente')dedans();else{signe=null;if(e==='bloque')bloque();else{demander();$('er').textContent='Ce code QR a déjà servi ou n\'est plus valable. Scanne celui affiché maintenant.'}}})}
  demander()}).catch(function(){etat('Le téléphone ne répond pas. Vérifie que le partage est ouvert.','non');setTimeout(depart,3000)})}
function demander(){etat('Pas encore relié','att');if(renf)montrerQr();else{voir('sCode');$('code').focus()}}
function bloque(){voir('sCode');etat('Accès bloqué','non');$('er').textContent='Trop d\'essais. Attends 10 minutes, ou scanne le code QR du téléphone.'}
$('fc').onsubmit=function(e){e.preventDefault();var c=$('code').value.replace(/\D/g,'');if(c.length!==6){$('er').textContent='Il faut 6 chiffres.';return}
 nouvelId();var s=utf('code:'+c);cles(s);$('er').textContent='';entrer('c',s).then(function(r){if(r==='ok'||r==='attente')dedans();else{signe=null;if(r==='bloque')bloque();else if(r==='scan'){renf=true;demander()}else{$('er').textContent=r==='code'?'Ce n\'est pas le bon code.':'Le téléphone a refusé.';$('code').select()}}}).catch(function(){$('er').textContent='Le téléphone ne répond pas.'})};
function montrerQr(){voir('sQr');nouvelId();var s=nacl.randomBytes(32),q=qrcode(0,'M');q.addData('CP1.'+id+'.'+b64(s));q.make();$('qr').innerHTML=q.createSvgTag({cellSize:4,margin:0,scalable:true});cles(s);
 (function guette(){if($('sQr').hidden)return;entrer('e',s).then(function(e){if(e==='ok'||e==='attente')dedans();else setTimeout(guette,1500)}).catch(function(){etat('Le téléphone ne répond pas.','non');setTimeout(guette,3000)})})()}

// ---- la liste, relue toutes les 2 s ----
var m,vus=null,avant='';
function lire(){clearTimeout(m);if(fini)return;envoi('GET','/liste',null,'arraybuffer').then(function(x){
 if(x.status===401){perdu();return}var j=ouvre(x);
 if(j.etat==='attente'){voir('sAtt');$('attT').textContent=renf?'Compare les deux écrans':'Accepte sur le téléphone';var c=chiffres();$('ch').textContent=renf?c.slice(0,3)+' '+c.slice(3):'';$('attP').hidden=!renf;etat('En attente de ton accord sur le téléphone','att');m=setTimeout(lire,1200);return}
 if($('sOk').hidden){voir('sOk')}etat(renf?'Relié au téléphone, tout est chiffré':'Relié au téléphone');$('e').classList.toggle('cad',renf);ecr=j.ecriture;$('z').hidden=!ecr;liste(j.fichiers);m=setTimeout(lire,d.hidden?10000:2000)
 }).catch(function(){etat('Partage arrêté sur le téléphone, ou réseau coupé. La page réessaie.','non');m=setTimeout(lire,4000)})}
function perdu(){refermer();signe=null;garder(null);voir('');etat('Tu n\'es plus relié : le téléphone a coupé l\'accès.','non');setTimeout(depart,2500)}
function t(o){return o<1024?o+' o':o<1048576?Math.round(o/1024)+' Ko':o<1073741824?(o/1048576).toFixed(1).replace('.',',')+' Mo':(o/1073741824).toFixed(2).replace('.',',')+' Go'}
var FLECHE='<svg class="i" viewBox="0 0 24 24"><path d="M12 4v12M7 11l5 5 5-5M5 20h14"/></svg>',cour=[],mini={},attend=[],vigne=false;
function voyable(f){return f.g&&f.g!=='aucun'}
function liste(L){var s=JSON.stringify(L);cour=L;if(s===avant)return;avant=s;var u=$('l'),k={};u.textContent='';attend=[];L.forEach(function(f){var c=f.nom+f.date,li=d.createElement('li'),b=d.createElement('button'),x=d.createElement('div'),g=d.createElement('b'),o=d.createElement('span'),w=d.createElement('button'),p;k[c]=1;if(vus&&!vus[c])li.className='n';
 if(mini[c]){p=d.createElement('img');p.alt='';p.src=mini[c]}else{p=d.createElement('div');p.className='ic';p.textContent=(/\.([^.]{1,4})$/.exec(f.nom)||['','···'])[1].toUpperCase();if(voyable(f)&&f.g!=='texte'&&attend.length<60)attend.push([f,c,p])}
 b.type=w.type='button';x.style.cssText='flex:1;min-width:0';g.textContent=f.nom;o.textContent=t(f.taille);x.appendChild(g);x.appendChild(o);b.appendChild(p);b.appendChild(x);b.onclick=function(){if(voyable(f))montrer(f);else prendre(f)};w.className='dl';w.setAttribute('aria-label','Télécharger '+f.nom);w.innerHTML=FLECHE;w.onclick=function(){prendre(f)};li.appendChild(b);li.appendChild(w);u.appendChild(li)});vus=vus||k;$('v').hidden=L.length>0;vignettes()}

// ---- voir avant de télécharger : le téléphone dessine, ici on n'a que des images ----
function image(f,page,max){return envoi('GET','/v/'+f.r+'/'+page+'/'+max,null,'arraybuffer').then(function(x){if(x.status!==200)throw new Error('rien');var b=new Uint8Array(x.response);if(renf){b=nacl.secretbox.open(b.subarray(24),b.subarray(0,24),boite);if(!b)throw new Error('abime')}return URL.createObjectURL(new Blob([b],{type:'image/jpeg'}))})}
function vignettes(){if(vigne||!attend.length||!$('vue').hidden)return;vigne=true;var q=attend.shift();function apres(){vigne=false;setTimeout(vignettes,20)}
 image(q[0],0,160).then(function(u){mini[q[1]]=u;if(q[2].parentNode){var i=d.createElement('img');i.alt='';i.src=u;q[2].parentNode.replaceChild(i,q[2])}apres()}).catch(apres)}
var ouvert=null,tour=0,urls=[],avantVue=null;
function vider(){tour++;urls.forEach(function(u){URL.revokeObjectURL(u)});urls=[];$('vC').textContent='';$('vC').className='';$('vC').onscroll=null}
function dit(x){var p=d.createElement('p');p.textContent=x;$('vC').appendChild(p);return p}
function voisin(k){var V=cour.filter(voyable),i=V.map(function(f){return f.r}).indexOf(ouvert.r);return i<0?null:V[i+k]}
function montrer(f){if($('vue').hidden){avantVue=d.activeElement;try{history.pushState({vue:1},'',location.pathname)}catch(e){}}
 vider();ouvert=f;var moi=tour,C=$('vC'),max=Math.min(1800,Math.max(1000,Math.round(Math.max(innerWidth,700)*Math.min(2,devicePixelRatio||1))));$('vue').hidden=false;d.body.style.overflow='hidden';$('vT').textContent=f.nom;$('vS').textContent=t(f.taille);$('vG').disabled=!voisin(-1);$('vD').disabled=!voisin(1);C.scrollTop=0;C.focus();var a=dit('Aperçu en cours…');
 envoi('GET','/v/'+f.r,null,'arraybuffer').then(function(x){if(moi!==tour)return;if(x.status!==200)throw new Error('rien');var j=ouvre(x);a.remove();
  if(j.genre==='texte'){var p=d.createElement('pre');p.textContent=j.texte;C.appendChild(p);if(j.suite)dit('Seul le début est affiché. Télécharge le fichier pour lire la suite.');return}
  if(j.genre==='aucun'){dit('Pas d\'aperçu possible : fichier protégé, abîmé ou d\'un type que le téléphone ne sait pas montrer. Tu peux quand même le télécharger.');return}
  var N=j.pages||1,P=[],i;if(N>1)$('vS').textContent=t(f.taille)+' · '+N+' pages';else C.className='un';for(i=0;i<N;i++){P.push(d.createElement('div'));P[i].className='pg';if(N>1)P[i].style.minHeight='70vh';C.appendChild(P[i])}if(j.genre==='video')$('vS').textContent=t(f.taille)+' · une image de la vidéo';
  var enc=false;function suite(){if(enc||moi!==tour)return;var h=C.clientHeight,i,r;for(i=0;i<N;i++){if(P[i].fait)continue;r=P[i].getBoundingClientRect();if(r.top<h*2&&r.bottom>-h)break}if(i>=N)return;enc=true;P[i].fait=true;
   image(f,i,max).then(function(u){if(moi!==tour){URL.revokeObjectURL(u);return}urls.push(u);var g=d.createElement('img');g.alt=N>1?'Page '+(i+1):f.nom;g.onload=function(){P[i].style.minHeight='0';enc=false;suite()};g.onerror=function(){enc=false};g.src=u;P[i].appendChild(g)}).catch(function(){if(moi!==tour)return;enc=false;P[i].textContent='Cette page ne s\'affiche pas.';suite()})}
  C.onscroll=suite;suite()}).catch(function(){if(moi===tour){a.remove();dit('L\'aperçu n\'a pas abouti. Vérifie que le partage est toujours ouvert.')}})}
function refermer(){if($('vue').hidden)return;vider();$('vue').hidden=true;d.body.style.overflow='';if(avantVue&&avantVue.isConnected)avantVue.focus();vignettes()}
function reculer(){if(history.state&&history.state.vue)history.back();else refermer()}
window.addEventListener('popstate',refermer);$('vX').onclick=reculer;$('vDl').onclick=function(){prendre(ouvert)};$('vG').onclick=function(){var f=voisin(-1);if(f)montrer(f)};$('vD').onclick=function(){var f=voisin(1);if(f)montrer(f)};
$('vC').onclick=function(e){if(e.target.tagName==='IMG')this.classList.toggle('gr')};
d.addEventListener('keydown',function(e){if($('vue').hidden)return;if(e.key==='Escape')reculer();else if(e.key==='ArrowLeft')$('vG').click();else if(e.key==='ArrowRight')$('vD').click();else if(e.key==='Tab'){var F=[].filter.call($('vue').querySelectorAll('button,#vC'),function(x){return !x.disabled}),i=F.indexOf(d.activeElement);e.preventDefault();F[(i+(e.shiftKey?-1:1)+F.length)%F.length].focus()}});
function ligne(nm){var li=d.createElement('li'),b=d.createElement('i'),s=d.createElement('span');li.appendChild(s);li.appendChild(b);$('p').appendChild(li);return{dit:function(x){s.textContent=nm+' : '+x},va:function(p){b.style.setProperty('--p',p+'%')},fin:function(x,ok){s.textContent=nm+x;if(ok)setTimeout(function(){li.remove()},4000);else{b.remove()}}}}
function b64std(b){var s='',i;for(i=0;i<b.length;i+=8192)s+=String.fromCharCode.apply(null,b.subarray(i,i+8192));return btoa(s)}
function sauver(url,nm){var a=d.createElement('a');a.href=url;if(nm)a.download=nm;d.body.appendChild(a);a.click();a.remove()}

// ---- récupérer ----
function prendre(f){
 if(!renf){var k=++n;sauver('/f/'+f.r+'?'+id+'.'+k+'.'+b64(hmac(signe,'LIEN\n'+f.r+'\n'+k),32),'');return}
 var L=ligne(f.nom),ch='/c/'+f.r,k2=++n,parts=[],reste=new Uint8Array(0),tete=null,i=0,vu=0,clos=false,appli=window.CAISSE&&CAISSE.debut?CAISSE:null;L.dit('en cours');if(appli&&!appli.debut(f.nom,f.taille)){L.fin(' : pas assez de place');return}
 function trames(){var q=0;for(;;){if(!tete){if(reste.length<8)break;tete=reste.slice(0,8);q=8;reste=reste.subarray(q);q=0}
  if(reste.length<4)break;var l=(reste[0]<<24|reste[1]<<16|reste[2]<<8|reste[3])>>>0;if(l>400000)throw new Error('abime');if(reste.length<4+l)break;
  var no=new Uint8Array(24);no.set(utf('partage1'));no.set(tete,8);var h=Math.floor(i/4294967296),b=i>>>0;no[16]=h>>>24;no[17]=h>>>16;no[18]=h>>>8;no[19]=h;no[20]=b>>>24;no[21]=b>>>16;no[22]=b>>>8;no[23]=b;
  var c=nacl.secretbox.open(reste.slice(4,4+l),no,boite);if(!c||clos)throw new Error('abime');clos=c[0]===1;if(appli){if(!appli.morceau(b64std(c.subarray(1))))throw new Error('coupe')}else parts.push(new Blob([c.subarray(1)]));vu+=c.length-1;i++;reste=reste.subarray(4+l);L.va(f.taille?Math.round(vu/f.taille*100):100)}}
 fetch(ch,{headers:{'X-I':id,'X-N':String(k2),'X-S':b64(hmac(signe,'GET\n'+ch+'\n'+k2),32)}}).then(function(r){if(!r.ok)throw new Error('refus');var g=r.body.getReader();
  return(function suite(){return g.read().then(function(x){if(x.done)return;reste=joint(reste,x.value);trames();return suite()})})()}).then(function(){if(!clos)throw new Error('coupe');if(appli){appli.fin(true);L.fin(' : récupéré',true);return}var u=URL.createObjectURL(new Blob(parts,{type:'application/octet-stream'}));sauver(u,f.nom);setTimeout(function(){URL.revokeObjectURL(u)},60000);L.fin(' : récupéré',true)}).catch(function(e){if(appli)appli.fin(false);L.fin(e.message==='abime'?' : contenu modifié en route, rien n\'est gardé':' : interrompu, recommence')})}

// ---- déposer, morceau par morceau ----
var file=[],occupe=false;
function envoyer(L){[].forEach.call(L,function(f){var g=ligne(f.name);g.dit('en attente');file.push([f,g])});un()}
function un(){if(occupe||!file.length)return;occupe=true;var q=file.shift(),f=q[0],g=q[1],dep='';
 function fin(txt,ok){occupe=false;g.fin(txt,ok);clearTimeout(m);lire();un()}
 var j=utf(JSON.stringify({nom:f.name,taille:f.size}));
 envoi('POST','/depot',renf?ferme(j):j,'arraybuffer').then(function(x){if(x.status!==200)throw new Error(texteDe(x.response));var r=ouvre(x);dep=r.d;return bout(0,r.morceau)}).then(function(){fin(' : arrivé sur le téléphone',true)}).catch(function(e){fin(' : '+(e.message==='reseau'?'l\'envoi n\'a pas abouti, recommence':e.message))});
 function bout(o,k){if(o>=f.size)return;return new Promise(function(ok,ko){var r=new FileReader();r.onload=function(){ok(new Uint8Array(r.result))};r.onerror=function(){ko(new Error('fichier illisible'))};r.readAsArrayBuffer(f.slice(o,o+k))}).then(function(b){var c=b;if(renf){var p=new Uint8Array(8),v=o,i;for(i=7;i>=0;i--){p[i]=v%256;v=Math.floor(v/256)}c=ferme(joint(p,b))}
  return envoi('POST','/depot/'+dep+'/'+o,c,'',function(e){var p=Math.round((o+b.length*(e.total?e.loaded/e.total:1))/f.size*100);g.va(p);g.dit(p+' %')}).then(function(x){if(x.status!==200)throw new Error(x.responseText||'refusé');return bout(o+b.length,k)})})}}
$('f').onchange=function(){envoyer(this.files);this.value=''};var z=$('z');
['dragenter','dragover'].forEach(function(e){d.addEventListener(e,function(x){x.preventDefault();z.className='z sur'})});['dragleave','drop'].forEach(function(e){d.addEventListener(e,function(x){x.preventDefault();if(e==='drop'||!x.relatedTarget)z.className='z'})});
d.addEventListener('drop',function(e){if(e.dataTransfer.files.length&&signe&&!$('sOk').hidden&&ecr)envoyer(e.dataTransfer.files)});
d.addEventListener('visibilitychange',function(){if(!d.hidden&&signe&&!$('sOk').hidden)lire()});
depart();
})();
