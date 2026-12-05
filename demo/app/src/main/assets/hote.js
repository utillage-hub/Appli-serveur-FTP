// Ce que l'hôte doit fournir à transfert.js : esc, el, store, parse, fmt, toast, clipCopy, haptic.
// Une application qui intègre le module a déjà ses versions : celles-ci sont le minimum.

function esc(s){ return String(s==null?'':s).replace(/[&<>"']/g,function(c){
  return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]; }); }

function el(html){ const t=document.createElement('template'); t.innerHTML=String(html).trim(); return t.content.firstElementChild; }

function store(k,v){ try{ if(v===undefined) return localStorage.getItem(k); localStorage.setItem(k,v); }catch(e){ return null; } }

function parse(s){ const n=parseFloat(String(s==null?'':s).replace(/\s/g,'').replace(',','.')); return isFinite(n)?n:NaN; }

function fmt(n,d){ return (+n).toLocaleString('fr-FR',{minimumFractionDigits:d||0,maximumFractionDigits:d||0}); }

let toastMin=null;
function toast(t){ const z=document.getElementById('toast'); if(!z) return; z.textContent=t; z.classList.add('vu');
  clearTimeout(toastMin); toastMin=setTimeout(function(){ z.classList.remove('vu'); },2600); }

function clipCopy(t){ try{ if(window.NBDemo){ NBDemo.copier(t); toast('Copié.'); return; } }catch(e){}
  try{ navigator.clipboard.writeText(t).then(function(){ toast('Copié.'); }); }catch(e){ toast('Copie impossible.'); } }

function haptic(){ try{ if(window.NBDemo) NBDemo.vibrer(); }catch(e){} }

// ---------- propre à l'appli de test ----------

function demoInit(){
  const v=document.getElementById('versions');
  try{ if(window.NBDemo) v.textContent='Module '+NBDemo.version()+' · '+NBDemo.android(); }catch(e){}
  document.getElementById('bRapport').addEventListener('click',function(){ clipCopy(demoRapport()); });
  const r=document.getElementById('bReglages');   // absent de l'artefact
  if(r) r.addEventListener('click',function(){ try{ NBDemo.reglages(); }catch(e){ toast('Indisponible.'); } });
}

function demoRapport(){
  const P=window.NBTransfert, L=[];
  L.push('== Rapport transfert de fichiers ==');
  try{ L.push('Module : '+NBDemo.version()); L.push(NBDemo.android()); }catch(e){ L.push('Hors application Android'); }
  L.push('Date : '+new Date().toLocaleString('fr-FR'));
  let e=null; try{ e=JSON.parse(P.ftpEtat()); }catch(x){}
  if(!e){ L.push('ftpEtat : aucune réponse'); return L.join('\n'); }
  L.push('Actif : '+e.actif+' · FTP '+e.port+' · web '+e.portWeb+' · écriture '+e.ecriture);
  L.push('Adresses : '+(e.adresses||[]).join(', '));
  L.push('Dossier : '+e.dossier);
  L.push('Reçus '+e.recus+' · envoyés '+e.envoyes+' · fichiers '+(e.fichiers||[]).length);
  L.push('Erreur : '+(e.erreur||'aucune'));
  L.push('Manques : '+((e.manque||[]).length?'\n  - '+e.manque.join('\n  - '):'aucun'));
  if(e.actif){ try{ JSON.parse(P.ftpTester()).forEach(function(t){ L.push((t[0]?'[ok] ':'[KO] ')+t[1]+' : '+t[2]); }); }catch(x){ L.push('Auto-test : échec'); } }
  L.push('-- Journal (récent en tête) --');
  (e.journal||[]).slice(0,30).forEach(function(j){ L.push(j); });
  return L.join('\n');
}
