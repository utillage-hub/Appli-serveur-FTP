// Encodeur de code QR, écrit à la main : mode octet, correction M, versions 1 à 10.
// Aucune dépendance. qrSvg(texte, taille) rend un <svg> prêt à insérer.
// Vérifié en décodant 68 codes avec OpenCV, dont celui affiché par l'application.

// ---------- Code QR ----------
// ---------- Code QR (mode octet, correction M, versions 1 à 10) ----------
// Écrit à la main pour rester dans un fichier unique, sans bibliothèque extérieure.
// Renvoie une matrice de booléens : qrMatrice('http://…') -> [[true,false,…], …]
function qrMatrice(texte){
  const oct=qrOctets(texte);
  // --- tables : par version, [codets totaux, codets de correction par bloc, blocs groupe 1, taille g1, blocs g2, taille g2]
  const T=[null,
    [26,10,1,16,0,0],   [44,16,1,28,0,0],   [70,26,1,44,0,0],   [100,18,2,32,0,0],
    [134,24,2,43,0,0],  [172,16,4,27,0,0],  [196,18,4,31,0,0],  [242,22,2,38,2,39],
    [292,22,3,36,2,37], [346,26,4,43,1,44]];
  let v=0;
  for(let i=1;i<=10;i++){
    const t=T[i], data=t[2]*t[3]+t[4]*t[5], entete=4+(i<10?8:16);
    if(oct.length*8+entete<=data*8){ v=i; break; }
  }
  if(!v) throw new Error('texte trop long pour un code QR');
  const [tot,ecb,g1,s1,g2,s2]=T[v], nData=g1*s1+g2*s2;

  // --- flux binaire : mode octet, longueur, données, terminaison, remplissage
  const bits=[];
  const put=(x,n)=>{ for(let i=n-1;i>=0;i--) bits.push((x>>i)&1); };
  put(4,4); put(oct.length, v<10?8:16);
  oct.forEach(o=>put(o,8));
  for(let i=0;i<4&&bits.length<nData*8;i++) bits.push(0);
  while(bits.length%8) bits.push(0);
  const codets=[];
  for(let i=0;i<bits.length;i+=8){ let o=0; for(let k=0;k<8;k++) o=(o<<1)|bits[i+k]; codets.push(o); }
  const bourre=[0xEC,0x11];
  for(let i=0;codets.length<nData;i++) codets.push(bourre[i%2]);

  // --- Reed-Solomon sur GF(256)
  const EXP=new Uint8Array(512), LOG=new Uint8Array(256);
  for(let i=0,x=1;i<255;i++){ EXP[i]=x; LOG[x]=i; x<<=1; if(x&256) x^=0x11D; }
  for(let i=255;i<512;i++) EXP[i]=EXP[i-255];
  const mul=(a,b)=>a&&b?EXP[LOG[a]+LOG[b]]:0;
  const genPoly=n=>{ let g=[1];
    for(let i=0;i<n;i++){ const nv=new Array(g.length+1).fill(0);
      for(let j=0;j<g.length;j++){ nv[j]^=mul(g[j],1); nv[j+1]^=mul(g[j],EXP[i]); }
      g=nv; }
    return g; };
  const gp=genPoly(ecb);
  const correction=bloc=>{ const r=bloc.concat(new Array(ecb).fill(0));
    for(let i=0;i<bloc.length;i++){ const c=r[i]; if(!c) continue;
      for(let j=1;j<gp.length;j++) r[i+j]^=mul(gp[j],c); }
    return r.slice(bloc.length); };

  // --- découpage en blocs puis entrelacement
  const blocs=[], ecs=[];
  let p=0;
  for(let i=0;i<g1;i++){ const b=codets.slice(p,p+s1); p+=s1; blocs.push(b); ecs.push(correction(b)); }
  for(let i=0;i<g2;i++){ const b=codets.slice(p,p+s2); p+=s2; blocs.push(b); ecs.push(correction(b)); }
  const flux=[];
  for(let i=0;i<Math.max(s1,s2);i++) blocs.forEach(b=>{ if(i<b.length) flux.push(b[i]); });
  for(let i=0;i<ecb;i++) ecs.forEach(e=>flux.push(e[i]));

  // --- trame
  const n=17+v*4;
  const M=Array.from({length:n},()=>new Array(n).fill(null));   // null = libre
  const poser=(r,c,val)=>{ if(r>=0&&r<n&&c>=0&&c<n) M[r][c]=val; };
  const repere=(r,c)=>{ for(let i=-1;i<=7;i++) for(let j=-1;j<=7;j++){
      const a=r+i,b=c+j; if(a<0||a>=n||b<0||b>=n) continue;
      const bord=i>=0&&i<=6&&j>=0&&j<=6;
      poser(a,b, bord&&(i===0||i===6||j===0||j===6||(i>=2&&i<=4&&j>=2&&j<=4))); } };
  repere(0,0); repere(0,n-7); repere(n-7,0);
  for(let i=8;i<n-8;i++){ M[6][i]=i%2===0; M[i][6]=i%2===0; }   // rythme
  const AL=[[],[],[6,18],[6,22],[6,26],[6,30],[6,34],[6,22,38],[6,24,42],[6,26,46],[6,28,50]][v];
  AL.forEach(r=>AL.forEach(c=>{
    if((r<9&&c<9)||(r<9&&c>n-10)||(r>n-10&&c<9)) return;
    for(let i=-2;i<=2;i++) for(let j=-2;j<=2;j++)
      poser(r+i,c+j, Math.max(Math.abs(i),Math.abs(j))!==1); }));
  M[n-8][8]=true;                                               // module sombre
  const reserve=(r,c)=>{ if(M[r][c]===null) M[r][c]='r'; };
  for(let i=0;i<9;i++){ reserve(8,i); reserve(i,8); }
  for(let i=0;i<8;i++){ reserve(8,n-1-i); reserve(n-1-i,8); }
  if(v>=7) for(let i=0;i<6;i++) for(let j=0;j<3;j++){ reserve(n-11+j,i); reserve(i,n-11+j); }

  // --- pose des données en zigzag
  let bi=0, montant=true;
  const bit=k=>(flux[k>>3]>>(7-(k&7)))&1;
  for(let col=n-1;col>0;col-=2){
    if(col===6) col--;
    for(let k=0;k<n;k++){
      const r=montant?n-1-k:k;
      for(const c of [col,col-1]) if(M[r][c]===null){
        M[r][c]= bi<flux.length*8 ? bit(bi)===1 : false; bi++; }
    }
    montant=!montant;
  }

  // --- choix du masque
  const COND=[ (i,j)=>(i+j)%2===0, (i,j)=>i%2===0, (i,j)=>j%3===0, (i,j)=>(i+j)%3===0,
    (i,j)=>(Math.floor(i/2)+Math.floor(j/3))%2===0, (i,j)=>(i*j)%2+(i*j)%3===0,
    (i,j)=>((i*j)%2+(i*j)%3)%2===0, (i,j)=>((i+j)%2+(i*j)%3)%2===0 ];
  const fige=M.map(l=>l.map(x=>x==='r'?'r':x));
  const estFixe=(r,c)=>fige[r][c]==='r'||estMotif(r,c);
  function estMotif(r,c){
    if(r===6||c===6) return true;
    if(r<9&&c<9) return true;
    if(r<9&&c>=n-8) return true;
    if(r>=n-8&&c<9) return true;
    for(const a of AL) for(const b of AL){
      if((a<9&&b<9)||(a<9&&b>n-10)||(a>n-10&&b<9)) continue;
      if(Math.abs(r-a)<=2&&Math.abs(c-b)<=2) return true; }
    if(v>=7&&((r<6&&c>=n-11&&c<n-8)||(c<6&&r>=n-11&&r<n-8))) return true;
    return false;
  }
  let meilleur=null, meilleurScore=Infinity;
  for(let m=0;m<8;m++){
    const G=fige.map((l,r)=>l.map((x,c)=> estFixe(r,c)?(x==='r'?false:!!x) : (!!x)!==COND[m](r,c) ));
    formatInfo(G,m);
    if(v>=7) versionInfo(G);
    const s=penalite(G);
    if(s<meilleurScore){ meilleurScore=s; meilleur=G; }
  }
  return meilleur;

  function formatInfo(G,m){
    const d=(0<<3)|m;                       // niveau M = 00
    let x=d<<10;
    for(let i=4;i>=0;i--) if(x&(1<<(i+10))) x^=0x537<<i;
    const f=((d<<10)|x)^0x5412;
    const b=i=>((f>>i)&1)===1;
    // première copie : le bit de poids fort occupe (8,0), le plus faible (0,8)
    const chemin=[[8,0],[8,1],[8,2],[8,3],[8,4],[8,5],[8,7],[8,8],[7,8],[5,8],[4,8],[3,8],[2,8],[1,8],[0,8]];
    chemin.forEach((p,k)=>{ G[p[0]][p[1]]=b(14-k); });
    // seconde copie : bits 0 à 7 sur la ligne 8 en partant de la droite, 8 à 14 sur la colonne 8 en descendant
    for(let i=0;i<=7;i++) G[8][n-1-i]=b(i);
    for(let i=8;i<=14;i++) G[n-15+i][8]=b(i);
    G[n-8][8]=true;
  }
  function versionInfo(G){
    const VI={7:0x07C94,8:0x085BC,9:0x09A99,10:0x0A4D3}[v];
    for(let i=0;i<18;i++){ const b=((VI>>i)&1)===1, r=Math.floor(i/3), c=i%3;
      G[r][n-11+c]=b; G[n-11+c][r]=b; }
  }
  function penalite(G){
    let s=0;
    const serie=l=>{ let c=1, t=0;
      for(let i=1;i<l.length;i++){ if(l[i]===l[i-1]) c++; else { if(c>=5) t+=c-2; c=1; } }
      if(c>=5) t+=c-2; return t; };
    for(let i=0;i<n;i++){ s+=serie(G[i]); s+=serie(G.map(l=>l[i])); }
    for(let i=0;i<n-1;i++) for(let j=0;j<n-1;j++)
      if(G[i][j]===G[i][j+1]&&G[i][j]===G[i+1][j]&&G[i][j]===G[i+1][j+1]) s+=3;
    const A=[true,false,true,true,true,false,true,false,false,false,false],
          B=[false,false,false,false,true,false,true,true,true,false,true];
    const cherche=l=>{ let t=0;
      for(let i=0;i+11<=l.length;i++){ let a=true,b=true;
        for(let k=0;k<11;k++){ if(l[i+k]!==A[k]) a=false; if(l[i+k]!==B[k]) b=false; }
        if(a) t+=40; if(b) t+=40; }
      return t; };
    for(let i=0;i<n;i++){ s+=cherche(G[i]); s+=cherche(G.map(l=>l[i])); }
    let noirs=0; G.forEach(l=>l.forEach(x=>{ if(x) noirs++; }));
    s+=Math.floor(Math.abs(noirs*100/(n*n)-50)/5)*10;
    return s;
  }
}
// UTF-8 sans dépendre de TextEncoder (absent de certains vieux navigateurs)
function qrOctets(t){
  const o=[];
  for(let i=0;i<t.length;i++){
    let c=t.charCodeAt(i);
    if(c<0x80) o.push(c);
    else if(c<0x800){ o.push(0xC0|(c>>6),0x80|(c&63)); }
    else if(c>=0xD800&&c<0xDC00&&i+1<t.length){
      const d=t.charCodeAt(++i); c=0x10000+((c-0xD800)<<10)+(d-0xDC00);
      o.push(0xF0|(c>>18),0x80|((c>>12)&63),0x80|((c>>6)&63),0x80|(c&63));
    } else { o.push(0xE0|(c>>12),0x80|((c>>6)&63),0x80|(c&63)); }
  }
  return o;
}
// Dessine la matrice en SVG, avec la marge blanche obligatoire (4 modules)
function qrSvg(texte,taille){
  let M; try{ M=qrMatrice(texte); }catch(e){ return ''; }
  const n=M.length, q=4, d=n+q*2;
  let p='';
  for(let r=0;r<n;r++) for(let c=0;c<n;c++) if(M[r][c]) p+='M'+(c+q)+' '+(r+q)+'h1v1h-1z';
  return '<svg class="qr" viewBox="0 0 '+d+' '+d+'" width="'+(taille||200)+'" height="'+(taille||200)+'" '+
    'role="img" aria-label="Code QR de l\'adresse de partage" shape-rendering="crispEdges">'+
    '<rect width="'+d+'" height="'+d+'" fill="#fff"/><path d="'+p+'" fill="#000"/></svg>';
}

// Petite animation : comment le partage fonctionne, en trois temps
