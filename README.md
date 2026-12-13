# BRIGADE · Sarthe

Wargame tactique au tour par tour sur une carte hexagonale de la Sarthe, emballé en application Android.

- Le jeu : `app/src/main/assets/index.html` (un seul fichier HTML/JS, sans dépendance).
- L'appli : une WebView plein écran qui charge ce fichier (`MainActivity.java`).

## Compilation

Chaque push sur `main` lance l'action **APK Android**, qui compile l'APK et le publie dans **Releases** (`brigade-sarthe.apk`).
On peut aussi la relancer à la main depuis l'onglet **Actions** → *APK Android* → *Run workflow*.

L'APK est signé avec une clé fixe (`app/debug.keystore`), donc chaque nouvelle version s'installe par-dessus la précédente.
Cette clé n'est pas secrète : elle convient pour un usage perso, pas pour le Play Store.

## Mettre à jour le jeu

Remplacer `app/src/main/assets/index.html` par la nouvelle version et pousser sur `main`.
