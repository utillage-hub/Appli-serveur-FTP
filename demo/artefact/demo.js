// Pont simulé pour l'artefact : même contrat que PontTransfert (PONT.md), sans réseau.
// Une page web ne peut pas ouvrir de port : tout ce qui circule ici est imité.
(function(){
  const IP='192.168.1.42';
  let actif=false, cfg={port:2121,ecriture:true}, recus=0, envoyes=0, minuteur=null;
  const fichiers=[
    {nom:'Plan atelier B.pdf',taille:812345,date:Date.now()-86400000},
    {nom:'Photo soudure 03.jpg',taille:2483021,date:Date.now()-3600000}
  ];
  const journal=[];
  function noter(t){ journal.unshift(new Date().toLocaleTimeString('fr-FR')+'  '+t); journal.length=Math.min(journal.length,60); }
  function rappel(f,a){ setTimeout(function(){ if(window[f]) window[f](a); },0); }
  function arrivee(){
    if(!actif) return;
    const n={nom:'Releve cotes '+(recus+1)+'.xlsx',taille:40000+Math.round(Math.random()*90000),date:Date.now()};
    fichiers.unshift(n); recus++; noter('Web : '+n.nom+' reçu ('+n.taille+' octets).');
  }
  let choix=null;
  function selecteur(){
    if(choix) return choix;
    choix=document.createElement('input'); choix.type='file'; choix.multiple=true; choix.hidden=true;
    choix.addEventListener('change',function(){
      const l=Array.from(choix.files||[]);
      l.forEach(function(f){ fichiers.unshift({nom:f.name,taille:f.size,date:Date.now()}); noter('Ajouté depuis cet appareil : '+f.name); });
      choix.value=''; rappel('__ftpAjout',l.length);
    });
    document.body.append(choix); return choix;
  }
  window.NBTransfert={
    ftpDispo:function(){ return '1'; },
    ftpDemarrer:function(j){ try{ cfg=JSON.parse(j); }catch(e){}
      actif=true; journal.length=0; noter('Partage ouvert (démo) : FTP '+cfg.port+', page '+(cfg.port+1)+'.');
      clearTimeout(minuteur); minuteur=setTimeout(arrivee,6000); return '{"ok":true}'; },
    ftpArreter:function(){ actif=false; clearTimeout(minuteur); noter('Partage fermé.'); },
    ftpEtat:function(){ return JSON.stringify({actif:actif,port:actif?cfg.port:0,portWeb:actif?cfg.port+1:0,adresses:[IP],
      dossier:'Android/data/…/files/Transfert (démo)',prive:true,ecriture:actif?cfg.ecriture:null,recus:recus,envoyes:envoyes,
      erreur:null,manque:[],fichiers:fichiers,journal:journal}); },
    ftpTester:function(){ return JSON.stringify([[true,'Serveur FTP ('+IP+':'+cfg.port+')','Répond correctement (simulé).'],
      [true,'Page navigateur ('+IP+':'+(cfg.port+1)+')','Répond correctement (simulé).']]); },
    ftpAjouter:function(){ selecteur().click(); },
    ftpOuvrir:function(nom){ toast('Démo : sur le téléphone, « '+nom+' » s\'ouvrirait avec l\'application adaptée.'); return '1'; },
    ftpPartager:function(nom){ toast('Démo : la feuille de partage d\'Android s\'ouvrirait pour « '+nom+' ».'); },
    ftpSupprimer:function(nom){ const k=fichiers.findIndex(function(f){ return f.nom===nom; });
      if(k<0) return null; fichiers.splice(k,1); noter('Supprimé : '+nom); return '1'; },
    ftpcLister:function(j){ let o={}; try{ o=JSON.parse(j); }catch(e){}
      setTimeout(function(){ rappel('__ftpc',{action:'liste',dossier:o.chemin||'/partage',entrees:[
        {nom:'Archives',dossier:true,taille:0},{nom:'Commande 2026-114.pdf',dossier:false,taille:154322},
        {nom:'Gamme usinage arbre.xlsx',dossier:false,taille:48211}]}); },700); },
    ftpcEnvoyer:function(j){ let o={}; try{ o=JSON.parse(j); }catch(e){}
      const l=o.fichiers||[]; let k=0;
      (function pas(){ if(k<l.length){ rappel('__ftpc',{action:'progres',nom:l[k],fait:k,total:l.length}); k++; envoyes++; setTimeout(pas,600); }
        else { noter(l.length+' fichier(s) envoyé(s) au serveur (démo).'); rappel('__ftpc',{action:'fini',fait:l.length}); } })(); }
  };
  window.NBDemo={ version:function(){ return '__VERSION__'; }, android:function(){ return 'Navigateur, mode démo'; },
    copier:function(t){ try{ navigator.clipboard.writeText(t).then(function(){ toast('Copié.'); },function(){ toast('Copie refusée par le navigateur.'); }); }catch(e){ toast('Copie impossible.'); } },
    vibrer:function(){}, reglages:function(){ toast('Réglages Android : seulement dans l\'application.'); } };
})();
