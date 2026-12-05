/* Sauvegarde sur un NAS — module transfert de fichiers (0.4.0).
   Le panneau se pose dans n'importe quel conteneur de l'application hôte :
     NasSauvegarde.dispo()                      vrai si le pont natif est là (application Android)
     NasSauvegarde.ouvrir(conteneur, options)   affiche le panneau ; renvoie { fermer() }
     NasSauvegarde.auto(options)                à l'ouverture de l'appli : sauvegarde si c'est le moment
     NasSauvegarde.resume()                     une ligne pour un menu (« Tous les mois · faite le 05/12 »)
   options : { toast(texte), apresRestauration(r) → Promise<texte>, appli }
   Le natif est décrit dans PONT.md (window.NBSauvegarde, rappels window.__nas).
   Compatible WebView Chrome 78 : ni ?. ni ??. */
(function () {
  "use strict";
  var PRESETS = [["0", 0, "month", "Désactivée"], ["1w", 1, "week", "Toutes les semaines"], ["2w", 2, "week", "Toutes les deux semaines"],
    ["1m", 1, "month", "Tous les mois"], ["3m", 3, "month", "Tous les trois mois"], ["custom", null, null, "Personnalisé…"]];
  var UNITES = { day: ["jour", "jours"], week: ["semaine", "semaines"], month: ["mois", "mois"] };
  var GARDER = [3, 6, 12, 24, 52];
  var ICONES = {
    ok: '<path d="M20 6 9 17l-5-5"/>',
    echec: '<path d="M12 9v4M12 17h.01"/><path d="M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"/>',
    reportee: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
    restauree: '<path d="M3 12a9 9 0 1 0 3-6.7L3 8"/><path d="M3 3v5h5"/>',
    regler: '<circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z"/>',
    cadenas: '<rect x="4" y="11" width="16" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/>'
  };
  function icone(n) { return '<svg class="nas-ic" viewBox="0 0 24 24" aria-hidden="true" focusable="false">' + (ICONES[n] || "") + "</svg>"; }
  function esc(t) { return String(t == null ? "" : t).replace(/[&<>"']/g, function (c) { return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]; }); }
  function pont() { var n = window.NB; if (n && n.nasDispo) return n; return window.NBSauvegarde || null; }
  function lire() { var p = pont(); if (!p) return null; try { var r = JSON.parse(p.nasReglages()); return r && r.ok === false ? null : r; } catch (e) { return null; } }
  function taille(o) { if (!o && o !== 0) return ""; if (o < 1024 * 1024) return Math.max(1, Math.round(o / 1024)) + " Ko"; return (o / 1048576).toFixed(o < 10485760 ? 1 : 0).replace(".", ",") + " Mo"; }
  function dateDe(v) { if (!v) return null; var d = typeof v === "number" ? new Date(v) : new Date(String(v).length <= 10 ? v + "T12:00:00" : v); return isNaN(d) ? null : d; }
  function jour(d) { return d.toLocaleDateString("fr-FR", { day: "2-digit", month: "2-digit", year: "numeric" }); }
  function quand(v) { var d = dateDe(v); if (!d) return ""; return jour(d) + " à " + d.toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" }); }
  function cadence(R) { var c = (R && R.cadence) || {}; return { n: Math.max(0, Math.min(365, Math.round(+c.n || 0))), unite: UNITES[c.unite] ? c.unite : "month", preset: c.preset || "" }; }
  function presetDe(c) { if (c.preset) return c.preset; for (var i = 0; i < PRESETS.length; i++) if (PRESETS[i][1] === c.n && PRESETS[i][2] === c.unite) return PRESETS[i][0]; return c.n ? "custom" : "0"; }
  function libelleCadence(c) {
    if (!c.n) return "désactivée";
    var p = presetDe(c); for (var i = 0; i < PRESETS.length; i++) if (PRESETS[i][0] === p && PRESETS[i][1] !== null) return PRESETS[i][3].toLowerCase();
    return c.n === 1 ? (c.unite === "week" ? "toutes les semaines" : c.unite === "day" ? "tous les jours" : "tous les mois") : "tous les " + c.n + " " + UNITES[c.unite][1];
  }
  function prochaine(R) {
    var c = cadence(R); if (!c.n) return null; var d = dateDe(R.derniere); if (!d) return new Date();
    d = new Date(d.getTime());
    if (c.unite === "day") d.setDate(d.getDate() + c.n); else if (c.unite === "week") d.setDate(d.getDate() + 7 * c.n); else d.setMonth(d.getMonth() + c.n);
    return d;
  }
  function pret(R) { return !!(R && R.hote && R.partage && R.mdpArchive); }
  function echue(R) { if (!pret(R) || !cadence(R).n) return false; var p = prochaine(R); return !p || new Date() >= p; }

  /* ---------- rappels du natif ---------- */
  var ecoutes = [], ENCOURS = null;    // ENCOURS : { quoi, auto, pourcent, texte }
  var avant = window.__nas;
  window.__nas = function (r) {
    if (r && r.action === "progres") { if (ENCOURS) { ENCOURS.pourcent = r.pourcent; ENCOURS.texte = r.texte; } }
    else if (r) ENCOURS = null;
    ecoutes.slice().forEach(function (f) { try { f(r); } catch (e) { } });
    if (typeof avant === "function") { try { avant(r); } catch (e) { } }
  };
  function ecouter(f) { ecoutes.push(f); return function () { ecoutes = ecoutes.filter(function (x) { return x !== f; }); }; }
  function demarrer(quoi, auto) { ENCOURS = { quoi: quoi, auto: !!auto, pourcent: 0, texte: "" }; }

  /* ---------- à l'ouverture de l'appli ---------- */
  function auto(opts) {
    opts = opts || {};
    var p = pont(), R = lire(); if (!p || !R || R.occupe || ENCOURS || !echue(R)) return false;
    var essai = dateDe(R.essai); if (essai && Date.now() - essai.getTime() < 3600000) return false;    // au plus un essai par heure
    demarrer("envoi", true);
    var stop = ecouter(function (r) {
      if (r.action === "fini") { stop(); if (opts.toast) opts.toast("Sauvegarde sur le NAS faite : " + taille(r.taille) + ", " + r.fichiers + " fichiers."); }
      else if (r.action === "reportee") { stop(); }
      else if (r.ok === false && r.action === "envoi") { stop(); if (opts.toast) opts.toast("Sauvegarde sur le NAS reportée : " + r.erreur + " Nouvel essai à la prochaine ouverture."); }
    });
    p.nasEnvoyer("auto");
    return true;
  }
  function resume() {
    var R = lire(); if (!R) return "";
    if (!pret(R)) return "À régler : adresse du NAS et mot de passe";
    var c = cadence(R), d = dateDe(R.derniere);
    return (c.n ? "Automatique " + libelleCadence(c) : "À la demande") + (d ? " · dernière le " + jour(d) : " · jamais faite");
  }

  /* ---------- le panneau ---------- */
  function ouvrir(boite, opts) {
    opts = opts || {};
    var p = pont();
    if (!p) { boite.innerHTML = '<div class="nas"><p class="nas-note">La sauvegarde sur un NAS se fait depuis l\'application Android, sur le Wi-Fi de la maison.</p></div>'; return { fermer: function () { } }; }
    var R = lire() || {}, liste = null, listeErr = "", restaurerNom = "", retour = { test: null, restau: null, form: {} }, oubli = false, oubliT = 0;
    var racine = document.createElement("div"); racine.className = "nas"; boite.innerHTML = ""; boite.appendChild(racine);
    var Z = function (n) { return racine.querySelector('[data-z="' + n + '"]'); };
    var occupe = function () { return !!ENCOURS || !!R.occupe; };

    function etatHTML() {
      var j = (R.journal || [])[0], d = dateDe(R.derniere), out = "";
      if (!pret(R)) return '<div class="nas-etat a-regler">' + icone("regler") + '<p><b>À régler</b><span>Indique ton NAS et choisis un mot de passe de chiffrement ci-dessous.</span></p></div>';
      if (j && (j.etat === "echec" || j.etat === "reportee") && (!d || dateDe(j.date) > d))
        out = '<p class="nas-alerte">' + icone(j.etat) + "<span><b>" + (j.etat === "echec" ? "Dernier essai en échec" : "Dernier essai reporté") + "</b> le " + esc(quand(j.date)) + " : " + esc(j.texte) + "</span></p>";
      var ok = d ? (function () { for (var i = 0; i < (R.journal || []).length; i++) if (R.journal[i].etat === "ok") return R.journal[i]; return null; })() : null;
      return '<div class="nas-etat">' + icone(d ? "ok" : "reportee") + "<p><b>" + (d ? "Dernière sauvegarde le " + esc(quand(R.derniere)) : "Aucune sauvegarde pour l'instant") + "</b>" +
        "<span>" + (ok && ok.taille ? esc(taille(ok.taille)) + " · " + esc(ok.fichiers) + " fichiers · " : "") + esc(cheminNas()) + "</span></p></div>" + out;
    }
    function cheminNas() { return "\\\\" + (R.hote || "?") + "\\" + (R.partage || "?") + (R.dossier ? "\\" + R.dossier : ""); }
    function progHTML() {
      if (!ENCOURS || (ENCOURS.quoi !== "envoi" && ENCOURS.quoi !== "restauration")) return "";
      var pc = Math.max(0, Math.min(100, ENCOURS.pourcent || 0)), t = ENCOURS.quoi === "envoi" ? (ENCOURS.auto ? "Sauvegarde automatique" : "Sauvegarde") : "Restauration";
      return '<div class="nas-barre" role="progressbar" aria-valuemin="0" aria-valuemax="100" aria-valuenow="' + pc + '" aria-label="' + t + '"><i style="width:' + pc + '%"></i></div>' +
        '<p class="nas-progt"><b>' + t + " · " + pc + " %</b><span>" + esc(ENCOURS.texte || "Connexion au NAS…") + "</span></p>";
    }
    function prochaineHTML() {
      var c = cadence(R);
      if (!c.n) return "Pas de sauvegarde automatique : seulement quand tu touches « Sauvegarder maintenant ».";
      var n = prochaine(R);
      return "Faite à l'ouverture de l'appli quand c'est le moment, sur le Wi-Fi seulement ; si le NAS ne répond pas, nouvel essai à l'ouverture suivante." +
        (pret(R) ? " Prochaine : " + (!R.derniere || new Date() >= n ? "dès la prochaine ouverture" : "le " + jour(n)) + "." : "");
    }
    function listeHTML() {
      if (ENCOURS && ENCOURS.quoi === "liste") return '<p class="nas-note" role="status">Lecture du dossier du NAS…</p>';
      if (listeErr) return '<p class="nas-msg mal" role="alert">' + icone("echec") + "<span>" + esc(listeErr) + "</span></p>";
      if (!liste) return "";
      if (!liste.length) return '<p class="nas-note">Aucune sauvegarde dans ce dossier pour l\'instant.</p>';
      return '<ul class="nas-svgs">' + liste.map(function (s) {
        var ouvert = restaurerNom === s.nom;
        return '<li class="nas-svg' + (ouvert ? " ouvert" : "") + '"><div class="nas-svgl"><p><b>' + esc(quand(s.date)) + "</b><span>" + esc(taille(s.taille)) + "</span></p>" +
          '<button type="button" class="nas-btn" data-a="restaurer" data-nom="' + esc(s.nom) + '"' + (ouvert ? ' aria-expanded="true"' : ' aria-expanded="false"') + (occupe() ? " disabled" : "") + ">Restaurer</button></div>" +
          (ouvert ? '<div class="nas-conf"><p>Restaurer la sauvegarde du <b>' + esc(quand(s.date)) + "</b> ? Ce qui manque sur le téléphone est remis à sa place, <b>rien n'est écrasé</b>" +
            (opts.apresRestauration ? " ; les données sont fusionnées (seules les opérations absentes sont ajoutées)." : ".") + "</p>" +
            '<label class="nas-lab" for="nasMdpR">Mot de passe de chiffrement <small>' + (R.mdpArchive ? "Seulement si ce n\'est pas celui enregistré" : "Celui choisi pour cette sauvegarde") + "</small></label>" +
            '<div class="nas-mdp"><input class="nas-champ" id="nasMdpR" type="password" autocomplete="off" autocapitalize="off" spellcheck="false"><button type="button" class="nas-voir" data-a="voir" data-c="nasMdpR" aria-label="Afficher le mot de passe" aria-pressed="false">Afficher</button></div>' +
            '<div class="nas-2"><button type="button" class="nas-btn p" data-a="restaurer-ok" data-nom="' + esc(s.nom) + '"' + (occupe() ? " disabled" : "") + '>Restaurer</button><button type="button" class="nas-btn" data-a="restaurer-non">Annuler</button></div></div>' : "") + "</li>";
      }).join("") + "</ul>";
    }
    function journalHTML() {
      var J = R.journal || []; if (!J.length) return '<p class="nas-note">Rien pour l\'instant.</p>';
      var nom = { ok: "Réussie", echec: "Échec", reportee: "Reportée", restauree: "Restaurée" };
      return '<ul class="nas-jnl">' + J.slice(0, 12).map(function (e) {
        var det = e.etat === "ok" ? [e.texte, taille(e.taille), e.fichiers + " fichiers"].filter(Boolean).join(" · ") : e.texte;
        return '<li class="' + esc(e.etat) + '">' + icone(e.etat) + "<p><b>" + (nom[e.etat] || esc(e.etat)) + "</b> <time>" + esc(quand(e.date)) + "</time><span>" + esc(det) + "</span></p></li>";
      }).join("") + "</ul>";
    }
    function msg(r) { return r ? '<p class="nas-msg ' + (r.ok ? "bien" : "mal") + '" role="' + (r.ok ? "status" : "alert") + '">' + icone(r.ok ? "ok" : "echec") + "<span>" + esc(r.texte) + "</span></p>" : ""; }
    function champ(id, lab, val, attrs, aide) {
      var e = retour.form[id];
      return '<div class="nas-bloc"><label class="nas-lab" for="' + id + '">' + lab + "</label>" +
        '<input class="nas-champ" id="' + id + '" value="' + esc(val) + '" ' + attrs + (e ? ' aria-invalid="true" aria-describedby="' + id + 'E"' : aide ? ' aria-describedby="' + id + 'A"' : "") + ">" +
        (e ? '<p class="nas-err" id="' + id + 'E">' + esc(e) + "</p>" : aide ? '<p class="nas-aide" id="' + id + 'A">' + aide + "</p>" : "") + "</div>";
    }
    function mdp(id, lab, enregistre, auto, aide) {
      var e = retour.form[id];
      return '<div class="nas-bloc"><label class="nas-lab" for="' + id + '">' + lab + (enregistre ? ' <small class="nas-tag">' + icone("cadenas") + "enregistré</small>" : "") + "</label>" +
        '<div class="nas-mdp"><input class="nas-champ" id="' + id + '" type="password" autocomplete="' + auto + '" autocapitalize="off" spellcheck="false"' + (e ? ' aria-invalid="true" aria-describedby="' + id + 'E"' : (aide || enregistre) ? ' aria-describedby="' + id + 'A"' : "") + '>' +
        '<button type="button" class="nas-voir" data-a="voir" data-c="' + id + '" aria-label="Afficher le mot de passe" aria-pressed="false">Afficher</button></div>' +
        (e ? '<p class="nas-err" id="' + id + 'E">' + esc(e) + "</p>" : (aide || enregistre) ? '<p class="nas-aide" id="' + id + 'A">' + (enregistre ? "Laisse vide pour garder celui enregistré." + (aide ? " " : "") : "") + aide + "</p>" : "") + "</div>";
    }
    function reglagesHTML() {
      return '<details class="nas-pli" data-z="regl"' + (pret(R) && !Object.keys(retour.form).length ? "" : " open") + '><summary><span><b>Réglages du NAS</b><small>' + (pret(R) ? esc(cheminNas()) : "Adresse, identifiant, chiffrement") + "</small></span></summary>" +
        '<div class="nas-form">' +
        champ("nasHote", "Adresse du NAS", R.hote || "", 'inputmode="url" autocapitalize="off" autocomplete="off" spellcheck="false" placeholder="192.168.1.20"', "Son adresse IP ou son nom sur le réseau. Une adresse complète \\\\NAS\\partage\\dossier marche aussi.") +
        champ("nasPartage", "Partage", R.partage || "", 'autocapitalize="off" autocomplete="off" spellcheck="false" placeholder="sauvegardes"', "Le dossier partagé du NAS (partage Windows, SMB 2 ou 3).") +
        champ("nasDossier", "Dossier dans le partage", R.dossier || "", 'autocomplete="off" spellcheck="false" placeholder="' + esc(opts.appli || R.appli || "") + '"', "Créé s'il n'existe pas.") +
        champ("nasUtil", "Utilisateur du NAS", R.utilisateur || "", 'autocapitalize="off" autocomplete="username" spellcheck="false" placeholder="Vide pour un partage invité"', "") +
        mdp("nasMdpNas", "Mot de passe du NAS", R.mdpNas, "current-password", "") +
        '<div class="nas-chiffre"><p class="nas-lab">' + icone("cadenas") + "Chiffrement de la sauvegarde</p>" +
        '<p class="nas-aide">Sans ce mot de passe, personne ne peut lire la sauvegarde sur le NAS, toi non plus : note-le en lieu sûr. Il reste dans le coffre du téléphone et n\'est jamais envoyé.</p>' +
        mdp("nasMdpA", "Mot de passe de chiffrement", R.mdpArchive, "new-password", "8 caractères au moins.") +
        '<div class="nas-bloc" data-z="conf" hidden><label class="nas-lab" for="nasMdpA2">Confirme le mot de passe</label><input class="nas-champ" id="nasMdpA2" type="password" autocomplete="new-password"' + (retour.form.nasMdpA2 ? ' aria-invalid="true" aria-describedby="nasMdpA2E"' : "") + ">" + (retour.form.nasMdpA2 ? '<p class="nas-err" id="nasMdpA2E">' + esc(retour.form.nasMdpA2) + "</p>" : "") + "</div></div>" +
        '<div class="nas-bloc"><label class="nas-lab" for="nasGarder">Sur le NAS, garder les</label><select class="nas-champ" id="nasGarder">' +
        GARDER.map(function (g) { return '<option value="' + g + '"' + (+(R.garder || 12) === g ? " selected" : "") + ">" + g + " dernières sauvegardes</option>"; }).join("") + "</select></div>" +
        '<div class="nas-2"><button type="button" class="nas-btn p" data-a="enregistrer">Enregistrer</button><button type="button" class="nas-btn" data-a="tester"' + (occupe() ? " disabled" : "") + ">Tester la connexion</button></div>" +
        '<div data-z="test">' + (ENCOURS && ENCOURS.quoi === "test" ? '<p class="nas-note" role="status">Connexion au NAS…</p>' : msg(retour.test)) + "</div>" +
        "</div></details>";
    }
    function cadenceHTML() {
      var c = cadence(R), pr = presetDe(c);
      return '<div class="nas-ligne"><label for="nasCad">Fréquence</label><select class="nas-champ" id="nasCad">' +
        PRESETS.map(function (x) { return '<option value="' + x[0] + '"' + (pr === x[0] ? " selected" : "") + ">" + x[3] + "</option>"; }).join("") + "</select></div>" +
        (pr === "custom" ? '<div class="nas-ligne nas-perso"><span>Toutes les</span><input class="nas-champ" id="nasCadN" type="number" inputmode="numeric" min="1" max="365" value="' + (c.n || 1) + '" aria-label="Nombre"><select class="nas-champ" id="nasCadU" aria-label="Unité">' +
          Object.keys(UNITES).map(function (k) { return '<option value="' + k + '"' + (c.unite === k ? " selected" : "") + ">" + UNITES[k][1] + "</option>"; }).join("") + "</select></div>" : "") +
        '<p class="nas-note" data-z="proch">' + prochaineHTML() + "</p>";
    }
    function rendre() {
      R = lire() || R;
      var J = R.journal || [];
      racine.innerHTML =
        '<div data-z="etat">' + etatHTML() + "</div>" +
        '<button type="button" class="nas-go" data-a="envoyer"' + (!pret(R) || occupe() ? " disabled" : "") + ">" + (ENCOURS && ENCOURS.quoi === "envoi" ? "Sauvegarde en cours…" : "Sauvegarder maintenant") + "</button>" +
        '<div class="nas-prog" data-z="prog" aria-live="polite">' + progHTML() + "</div>" +
        (pret(R) ? "" : reglagesHTML()) +
        "<h4>Sauvegardes sur le NAS</h4>" +
        '<button type="button" class="nas-btn large" data-a="lister"' + (!pret(R) || occupe() ? " disabled" : "") + ">" + (liste ? "Actualiser la liste" : "Voir les sauvegardes du NAS") + "</button>" +
        '<div data-z="liste">' + listeHTML() + "</div>" +
        '<div data-z="restau">' + msg(retour.restau) + "</div>" +
        "<h4>Sauvegarde automatique</h4>" + cadenceHTML() +
        (pret(R) ? "<h4>Le NAS</h4>" + reglagesHTML() : "") +
        '<details class="nas-pli"><summary><span><b>Journal</b><small>' + (J.length ? J.length + " entrée" + (J.length > 1 ? "s" : "") : "vide") + "</small></span></summary>" + journalHTML() + "</details>" +
        ((R.hote || R.mdpArchive) ? '<button type="button" class="nas-oubli" data-a="oublier"' + (occupe() ? " disabled" : "") + ">" + (oubli ? "Toucher encore pour tout oublier" : "Oublier les réglages et les mots de passe") + "</button>" : "");
    }
    // mises à jour partielles : on ne touche pas aux champs en cours de saisie
    function rafraichirProgres() {
      var z = Z("prog"); if (z) z.innerHTML = progHTML();
      var b = racine.querySelector('[data-a="envoyer"]'); if (b) { b.disabled = !pret(R) || occupe(); b.textContent = ENCOURS && ENCOURS.quoi === "envoi" ? "Sauvegarde en cours…" : "Sauvegarder maintenant"; }
      [].forEach.call(racine.querySelectorAll('[data-a="tester"],[data-a="lister"],[data-a="restaurer"],[data-a="restaurer-ok"],[data-a="oublier"]'), function (x) { x.disabled = occupe() || (x.dataset.a === "lister" && !pret(R)); });
    }
    function relire() { R = lire() || R; var z = Z("etat"); if (z) z.innerHTML = etatHTML(); z = Z("proch"); if (z) z.innerHTML = prochaineHTML(); }

    function valeurs() {
      var v = function (id) { var e = racine.querySelector("#" + id); return e ? e.value : ""; };
      return { hote: v("nasHote").trim(), partage: v("nasPartage").trim(), dossier: v("nasDossier").trim(), utilisateur: v("nasUtil").trim(), mdpNas: v("nasMdpNas"), mdpArchive: v("nasMdpA"), mdpArchive2: v("nasMdpA2"), garder: +v("nasGarder") || 12 };
    }
    function enregistrer() {
      var x = valeurs(), err = {};
      if (!x.hote) err.nasHote = "Indique l'adresse du NAS.";
      if (!x.partage && !/[\\\/]/.test(x.hote.replace(/^smb:\/\//i, "").replace(/^[\\\/]+/, ""))) err.nasPartage = "Indique le nom du partage.";
      if (x.mdpArchive && x.mdpArchive.length < 8) err.nasMdpA = "8 caractères au moins.";
      else if (x.mdpArchive && x.mdpArchive !== x.mdpArchive2) err.nasMdpA2 = "Les deux mots de passe ne sont pas les mêmes.";
      if (!x.mdpArchive && !R.mdpArchive) err.nasMdpA = "Choisis un mot de passe de chiffrement.";
      retour.form = err;
      if (Object.keys(err).length) {
        var garde = valeurs(); rendre(); remettre(garde);
        var premier = racine.querySelector('[aria-invalid="true"]'); if (premier) premier.focus();
        return false;
      }
      var r = {}; try { r = JSON.parse(p.nasRegler(JSON.stringify({ hote: x.hote, partage: x.partage, dossier: x.dossier, utilisateur: x.utilisateur, mdpNas: x.mdpNas, mdpArchive: x.mdpArchive, garder: x.garder }))); } catch (e) { r = { ok: false, erreur: "Réponse illisible du téléphone." }; }
      if (r.ok === false) { retour.test = { ok: false, texte: r.erreur }; rendre(); return false; }
      R = lire() || R; retour.test = { ok: true, texte: "Réglages enregistrés." }; rendre();
      return true;
    }
    function remettre(v) {
      var m = { nasHote: v.hote, nasPartage: v.partage, nasDossier: v.dossier, nasUtil: v.utilisateur, nasMdpNas: v.mdpNas, nasMdpA: v.mdpArchive, nasMdpA2: v.mdpArchive2 };
      Object.keys(m).forEach(function (id) { var e = racine.querySelector("#" + id); if (e) e.value = m[id]; });
      var c = Z("conf"); if (c) c.hidden = !v.mdpArchive;
    }
    function sale() { var x = valeurs(); return x.hote !== (R.hote || "") || x.partage !== (R.partage || "") || x.dossier !== (R.dossier || "") || x.utilisateur !== (R.utilisateur || "") || !!x.mdpNas || !!x.mdpArchive || x.garder !== +(R.garder || 12); }

    racine.addEventListener("click", function (e) {
      var b = e.target.closest("[data-a]"); if (!b || b.disabled) return;
      var a = b.dataset.a;
      if (a === "voir") { var c = racine.querySelector("#" + b.dataset.c); if (c) { var vis = c.type === "password"; c.type = vis ? "text" : "password"; b.textContent = vis ? "Masquer" : "Afficher"; b.setAttribute("aria-pressed", vis ? "true" : "false"); b.setAttribute("aria-label", vis ? "Masquer le mot de passe" : "Afficher le mot de passe"); } return; }
      if (a === "enregistrer") { enregistrer(); return; }
      if (a === "tester") {
        if (sale() && !enregistrer()) return;
        demarrer("test"); retour.test = null; var z = Z("test"); if (z) z.innerHTML = '<p class="nas-note" role="status">Connexion au NAS…</p>'; rafraichirProgres();
        p.nasTester(); return;
      }
      if (a === "envoyer") { demarrer("envoi"); retour.restau = null; rendre(); p.nasEnvoyer("main"); return; }
      if (a === "lister") { demarrer("liste"); listeErr = ""; var zl = Z("liste"); if (zl) zl.innerHTML = listeHTML(); rafraichirProgres(); p.nasLister(); return; }
      if (a === "restaurer") { restaurerNom = restaurerNom === b.dataset.nom ? "" : b.dataset.nom; Z("liste").innerHTML = listeHTML(); var f = racine.querySelector('[data-a="restaurer-ok"]'); if (f) { f.focus(); f.scrollIntoView({ block: "nearest" }); } return; }
      if (a === "restaurer-non") { restaurerNom = ""; Z("liste").innerHTML = listeHTML(); return; }
      if (a === "restaurer-ok") { var m = racine.querySelector("#nasMdpR"); demarrer("restauration"); retour.restau = null; restaurerNom = ""; rendre(); p.nasRestaurer(b.dataset.nom, m ? m.value : ""); return; }
      if (a === "oublier") {
        if (!oubli) { oubli = true; b.textContent = "Toucher encore pour tout oublier"; clearTimeout(oubliT); oubliT = setTimeout(function () { oubli = false; if (b.isConnected) b.textContent = "Oublier les réglages et les mots de passe"; }, 4000); return; }
        oubli = false; var r = {}; try { r = JSON.parse(p.nasOublier()); } catch (x) { }
        if (r.ok === false) { if (opts.toast) opts.toast(r.erreur); return; }
        liste = null; retour = { test: null, restau: null, form: {} }; R = lire() || {}; rendre(); if (opts.toast) opts.toast("Réglages du NAS oubliés. Les sauvegardes déjà sur le NAS y restent.");
      }
    });
    racine.addEventListener("input", function (e) { if (e.target.id === "nasMdpA") { var c = Z("conf"); if (c) c.hidden = !e.target.value; } });
    racine.addEventListener("change", function (e) {
      var id = e.target.id, c = cadence(R);
      if (id === "nasCad") {
        var x = PRESETS.filter(function (y) { return y[0] === e.target.value; })[0];
        if (x[1] !== null) c = { n: x[1], unite: x[2], preset: x[0] }; else c = { n: c.n || 10, unite: c.n ? c.unite : "day", preset: "custom" };
      } else if (id === "nasCadN" || id === "nasCadU") {
        var n = racine.querySelector("#nasCadN"), u = racine.querySelector("#nasCadU");
        c = { n: Math.max(1, Math.min(365, Math.round(+n.value || 1))), unite: u.value, preset: "custom" };
      } else return;
      try { p.nasRegler(JSON.stringify({ cadence: c })); } catch (x) { }
      var garde = valeurs(); R = lire() || R; rendre(); remettre(garde);
      if (id === "nasCad" && c.preset === "custom") { var f = racine.querySelector("#nasCadN"); if (f) f.focus(); }
    });

    var stop = ecouter(function (r) {
      if (!racine.isConnected) { stop(); return; }
      if (r.action === "progres") { rafraichirProgres(); return; }
      if (r.action === "test") { retour.test = r.ok ? { ok: true, texte: "Connexion réussie : le dossier du NAS est accessible en écriture." } : { ok: false, texte: r.erreur }; ENCOURS = null; var z = Z("test"); if (z) z.innerHTML = msg(retour.test); rafraichirProgres(); return; }
      if (r.ok === false && r.action === "liste") { ENCOURS = null; listeErr = r.erreur; liste = null; Z("liste").innerHTML = listeHTML(); rafraichirProgres(); return; }
      if (r.action === "liste") { ENCOURS = null; liste = (r.sauvegardes || []).map(function (s) { return { nom: s.nom, taille: s.taille, date: s.date }; }); listeErr = ""; Z("liste").innerHTML = listeHTML(); rafraichirProgres(); var bl = racine.querySelector('[data-a="lister"]'); if (bl) bl.textContent = "Actualiser la liste"; return; }
      if (r.ok === false && r.action === "test") { ENCOURS = null; retour.test = { ok: false, texte: r.erreur }; var zt = Z("test"); if (zt) zt.innerHTML = msg(retour.test); rafraichirProgres(); return; }
      if (r.action === "fini") { var g = valeurs(); liste = null; retour.restau = { ok: true, texte: "Sauvegarde faite : " + r.fichiers + " fichiers, " + taille(r.taille) + (r.effacees ? ", " + r.effacees + " ancienne" + (r.effacees > 1 ? "s" : "") + " effacée" + (r.effacees > 1 ? "s" : "") : "") + "." }; rendre(); remettre(g); return; }
      if (r.action === "restauree") {
        var g2 = valeurs();
        var base = r.remis + " fichier" + (r.remis > 1 ? "s" : "") + " remis" + (r.identiques ? ", " + r.identiques + " déjà à jour" : "");
        retour.restau = { ok: true, texte: base + "." }; rendre(); remettre(g2);
        if (opts.apresRestauration) {
          Promise.resolve(opts.apresRestauration(r)).then(function (t) { retour.restau = { ok: true, texte: base + (t ? " · " + t : "") + "." }; var z = Z("restau"); if (z) z.innerHTML = msg(retour.restau); })
            .catch(function (x) { retour.restau = { ok: false, texte: base + ", mais la fusion des données a échoué : " + (x && x.message || x) }; var z = Z("restau"); if (z) z.innerHTML = msg(retour.restau); });
        }
        return;
      }
      if (r.action === "reportee") { relire(); rafraichirProgres(); return; }
      if (r.ok === false) { var g3 = valeurs(); retour.restau = { ok: false, texte: (r.action === "restauration" ? "Restauration impossible : " : r.action === "envoi" ? "Sauvegarde impossible : " : "") + r.erreur }; rendre(); remettre(g3); }
    });
    rendre();
    return { fermer: stop, rendre: rendre };
  }

  window.NasSauvegarde = { dispo: function () { return !!pont(); }, ouvrir: ouvrir, auto: auto, resume: resume, echue: function () { return echue(lire()); }, version: "0.4.0" };
})();
