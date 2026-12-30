# RawOs

Launcher Android inspiré de Nothing OS : cadres carrés en léger relief, monochrome, matrice de points, un seul rouge.

![Accueil, changement de page, recherche, lancement, thème clair](docs/apercu.png)

(Aperçu produit par les tests, avec des apps factices.)

## Utilisation

| Geste | Effet |
| --- | --- |
| Glisser à gauche / à droite | Change de page, les apps entières s'étirent puis reprennent leur forme |
| Tourner le téléphone d'un coup de poignet | Pareil, vers la droite = page suivante (si le téléphone a un gyroscope) |
| Glisser vers le haut | Ouvre la recherche |
| Toucher une app | Le logo grossit depuis le centre (0,25 s), puis l'app |
| Appui long sur une app | Menu ; en gardant le doigt et en bougeant, déplace l'app (dock compris) |
| Appui long sur l'horloge ou un vide, ou app « RawOs » | Réglages |

Réglages : launcher par défaut, thème sombre/clair, icônes mono/couleur, fond d'écran, animation, son, rotation.

## Installer

Android 8.0 ou plus. Installer `app-release.apk`, ouvrir RawOs, puis appui long sur l'horloge > **Launcher par défaut**.

## Compiler

Il faut un JDK 17+ et le SDK Android 35.

```sh
./gradlew :app:assembleRelease      # app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest    # tests + captures dans app/build/shots
```

`app/sideload.keystore` est une clé de développement publique : elle permet à chaque build de mettre à jour le précédent.
Utiliser une clé privée avant toute publication sur un store.

## Code

| Fichier | Rôle |
| --- | --- |
| `HomeView.kt` | Pages, étirement, dock, glisser-déposer |
| `Frames.kt` | Cadres : apps, horloge, date, batterie |
| `Plate.kt` | Relief des cadres |
| `SearchPanel.kt` | Recherche |
| `BootView.kt`, `Chime.kt` | Animation et son de lancement |
| `Apps.kt` | Liste des apps, icônes redessinées pour remplir un carré |
| `Logic.kt` | Tri de la recherche, fusion de la disposition, détection de la rotation |

Polices : [Doto](https://github.com/oliverlalan/Doto) et [Martian Mono](https://github.com/evilmartians/mono), licence OFL (voir `licenses/`).
RawOs n'est pas affilié à Nothing Technology.
