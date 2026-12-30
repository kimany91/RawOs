# RawOs

Launcher Android inspiré de Nothing OS : cadres carrés en léger relief, monochrome, matrice de points, un seul rouge.

![Accueil, changement de page, recherche, lancement, thème clair](docs/apercu.png)

(Aperçu produit par les tests, avec des apps factices.)

## Utilisation

| Geste | Effet |
| --- | --- |
| Glisser à gauche / à droite | Change de page, les apps restent accrochées et se tendent, puis tout lâche d'un coup vers la page suivante |
| Tourner le téléphone d'un coup de poignet | Pareil, vers la droite = page suivante (si le téléphone a un gyroscope) |
| Glisser vers le haut | Ouvre la recherche |
| Toucher une app | Le logo grossit depuis le centre (0,25 s), puis l'app |
| Appui long sur une app | Menu (ajouter à l'accueil, retirer…) ; en gardant le doigt et en bougeant, déplace l'app (dock compris) |
| Appui long sur l'horloge ou un vide, ou app « RawOs » | Réglages |

L'accueil ne montre que les apps choisies (réglages > **Apps de l'accueil**) ; toutes les autres sont dans la recherche.
Pour créer une page, déplacer une app jusqu'au bord droit de l'écran.

Réglages : launcher par défaut, apps de l'accueil, sources de recherche, thème sombre/clair, icônes mono/couleur, fond d'écran, animation, son, rotation.

## Recherche

Une seule barre pour tout : apps et leurs raccourcis, paramètres du téléphone, contacts (appel et message directs), appels, agenda, fichiers et dossiers, photos et vidéos, calculs.

- Tolère les accents oubliés, les mots dans le désordre, une faute de frappe et les chiffres à la place des lettres (`4lex` trouve Alex).
- Comprend les dates pour les photos et l'agenda (`hier`, `26 décembre`, `2024`) et les types (`photo`, `vidéo`, `capture`).
- Chaque source s'autorise depuis la carte « Chercher aussi dans ». Les raccourcis d'apps demandent que RawOs soit le launcher par défaut.
- Tout reste sur le téléphone : l'app n'a pas la permission internet.
- Non couverts : le texte à l'intérieur des photos et les SMS.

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
| `SearchPanel.kt`, `Results.kt`, `Glyph.kt` | Recherche : panneau, cartes de résultats, pictogrammes |
| `Finder.kt`, `Smart.kt` | Sources de la recherche, calculs et dates |
| `BootView.kt`, `Chime.kt` | Animation et son de lancement |
| `Apps.kt`, `Icons.kt` | Liste des apps ; toute icône ramenée à un carré plein avec un logo de taille commune |
| `Logic.kt` | Tri de la recherche, pages de l'accueil, détection de la rotation |

Polices : [Doto](https://github.com/oliverlalan/Doto) et [Martian Mono](https://github.com/evilmartians/mono), licence OFL (voir `licenses/`).
RawOs n'est pas affilié à Nothing Technology.
