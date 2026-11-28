"""Construit l'artefact de démonstration à partir des fichiers du module.
Usage : python3 demo/artefact/construire.py  →  demo/artefact/build/index.html
Une seule source : web/ du module et la page de l'appli de test. Rien n'est recopié à la main."""
import pathlib, re
ici = pathlib.Path(__file__).resolve().parent
depot = ici.parents[1]
assets = depot / "demo/app/src/main/assets"
lire = lambda p: p.read_text(encoding="utf-8")
version = lire(depot / "VERSION").strip()

page = lire(assets / "index.html")
page = page.replace('<link rel="stylesheet" href="hote.css">', "<style>\n" + lire(assets / "hote.css") + "\n</style>")
page = page.replace('<link rel="stylesheet" href="transfert.css">', "<style>\n" + lire(depot / "web/transfert.css") + "\n" + lire(ici / "demo.css") + "\n</style>")
scripts = {"hote.js": lire(assets / "hote.js"), "qr.js": lire(depot / "web/qr.js"), "transfert.js": lire(depot / "web/transfert.js")}
for nom, js in scripts.items():
    page = page.replace(f'<script src="{nom}"></script>', "<script>\n" + js.replace("</script", "<\\/script") + "\n</script>")
# le pont simulé passe avant tout le reste
demo = lire(ici / "demo.js").replace("__VERSION__", version)
page = page.replace("<body>", "<body>\n" + lire(ici / "bandeau.html") + "\n<script>\n" + demo + "\n</script>", 1)
page = page.replace("<title>Transfert de fichiers — test</title>", "<title>Transfert de fichiers</title>")
page = page.replace('<button class="btn" type="button" id="bReglages">Réglages Android de l\'appli</button>', "")
assert "src=" not in re.sub(r"<img[^>]*>", "", page), "un fichier externe est resté"
sortie = ici / "build/index.html"
sortie.parent.mkdir(exist_ok=True)
sortie.write_text(page, encoding="utf-8")
print(sortie, len(page), "octets, module", version)
