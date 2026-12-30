# RawOs

Launcher Android inspiré de Nothing OS : cadres carrés en léger relief, monochrome, matrice de points, une seule couleur vive, rouge ou au choix.

![Tiroir ouvert, recherche, menu d’une app, memento mori, TASK, réglages : style et comptes](docs/apercu.png)

(Aperçu produit par les tests, avec des apps factices.)

## Utilisation

| Geste | Effet |
| --- | --- |
| Glisser à gauche / à droite | Change de page : elle suit le doigt, puis les colonnes se mettent en place en cascade, chacune sur son ressort |
| Glisser vers la droite depuis la première page | TASK, les torches |
| Tourner le téléphone d'un coup de poignet | Pareil, vers la droite = page suivante (si le téléphone a un gyroscope) |
| Glisser vers le haut | Une flèche monte, le fond se floute et la flèche devient la barre de recherche, en bas sous le pouce |
| Toucher la barre | Elle s'élargit et monte avec le clavier ; Entrée la fait redescendre pour laisser la place aux résultats |
| Toucher l'heure | Memento mori |
| Déposer une app sur une autre | Crée un tiroir |
| Toucher une app | Le logo grossit depuis le centre (0,25 s), puis l'app |
| Appui long sur une app | Menu accroché à l'icône (raccourcis de l'app, ajouter ou retirer de l'accueil, infos, désinstaller), jamais sous le clavier ; en gardant le doigt et en bougeant, déplace l'app (dock compris) |
| App « RawOs », ou appui long sur l'horloge ou un vide | Réglages |

L'accueil ne montre que les apps choisies (réglages > **Accueil** > **Apps de l'accueil**) ; toutes les autres sont dans la recherche.
Pour créer une page, déplacer une app jusqu'au bord droit de l'écran.

Les réglages sortent du carré de RawOs et ont quatre onglets, qu'on change en glissant, en touchant la barre ou en tournant le téléphone :

- **Style** : aperçu vivant de l'accueil, thème sombre/clair, icônes mono/couleur, fond uni ou photo, couleur secondaire. Le changement part du doigt, en vague de carrés.
- **Accueil** : launcher par défaut, apps de l'accueil, animation d'ouverture, son, rotation.
- **Comptes** : Spotify, Instagram, et ce que la recherche peut lire (contacts, appels, agenda, fichiers).
- **Outils** : TASK, rappels des flammes, Memento Mori, paramètres du téléphone.

## Couleur

Réglages > **Style** : 80 nuances en 10 familles (vert sauge, vert pomme, bleu ciel, rose poudré, néon…). Elle remplace le rouge partout, l'aperçu changeant en direct.

- Une nuance qui se fondrait dans le thème sombre ou clair est ajustée juste assez pour rester visible.
- Restent rouges, parce qu'ils alertent : la batterie faible, les appels manqués et les croix de TASK. L'icône de RawOs dans les autres apps du système ne change pas non plus.

## Tiroirs

Déposer une app pile sur une autre crée un tiroir ; la déposer entre deux apps la range à cet endroit.
Le cadre du tiroir grandit jusqu'au milieu de l'écran (0,3 s), et les petites icônes en sortent.

- Toucher le nom pour le changer. Sans nom, il prend la catégorie commune de ses apps si Android la connaît.
- Appui long puis glisser : change l'ordre, ou sort l'app si on la tire hors du panneau.
- Appui long sur le tiroir : le défaire. Il disparaît seul quand il ne reste qu'une app.
- 20 apps au plus. Marche aussi dans le dock.

## TASK

À gauche de la première page. Chaque tâche est une torche : sa flamme, de la couleur choisie, faiblit jusqu'à l'échéance.

- **Créer** : un titre, ce que l'on jure (« fait 1 séance de salle ») et une cadence : tous les jours, jours précis, tant de fois par semaine ou par mois.
- **Raviver** : faire l'action, puis toucher « Je jure avoir… ». Une fois par jour au plus.
- **Haut et bas** pour passer d'une torche à l'autre. En haut, le nombre de torches allumées ; une petite flamme près des points de l'accueil prend la couleur quand l'une attend.
- **Épingle** : cette torche est la première à l'ouverture.
- **Série** : +1 à chaque serment, retour à zéro à la première échéance manquée. Le jour de création ne compte jamais comme manqué.
- **Calendrier** : une flamme les jours tenus, une croix rouge les jours manqués. Pour « 3× par semaine », la croix tombe le jour où ce n'est plus rattrapable.
- **Rappels** le dernier jour, vers 19 h puis 22 h. Android peut les décaler un peu pour économiser la batterie.
- « … » : modifier, annuler le serment du jour, supprimer.

Rien ne quitte le téléphone, sauf la sauvegarde Android si elle est activée.

## Memento mori

Toucher l'heure (ou l'app « Memento ») demande la date de naissance, puis montre la vie en semaines, un carré chacune : vécues, à venir, et celle en cours en rouge.

- **Vie**, **Année**, **Jour** : les carrés de la semaine en cours se déplient en jours, puis en minutes.
- Laisser le doigt sur la grille : une loupe donne la date et l'âge.
- Toucher la date pour la changer, ainsi que la durée de vie prise en compte (80 ans au départ).

La date ne quitte pas le téléphone.

## Recherche

Une seule barre pour tout : apps et leurs raccourcis, paramètres du téléphone, contacts (appel et message directs), appels, agenda, fichiers et dossiers, photos et vidéos, calculs.

- Tolère les accents oubliés, les mots dans le désordre, une faute de frappe et les chiffres à la place des lettres (`4lex` trouve Alex).
- Comprend les dates pour les photos et l'agenda (`hier`, `26 décembre`, `2024`) et les types (`photo`, `vidéo`, `capture`).
- Chaque source s'autorise depuis la carte « Chercher aussi dans ». Les raccourcis d'apps demandent que RawOs soit le launcher par défaut.
- Ce qui est souvent ouvert remonte dans les résultats.
- Tout reste sur le téléphone, sauf ce qui est tapé si Spotify est connecté (voir plus bas).
- Non couverts : le texte à l'intérieur des photos et les SMS.

### Instagram

Toucher un compte ouvre son profil, l'icône message ouvre la conversation.
Instagram ne donne à aucune app la liste des gens suivis : elle vient de l'export que chacun peut demander pour son propre compte.

1. Dans la recherche : **Chercher aussi dans > Instagram > Demander mon export**, choisir « Followers et suivis », depuis le début.
2. Une fois le ZIP téléchargé, le choisir (RawOs le trouve seul s'il a accès aux fichiers).

La recherche se fait sur les noms d'utilisateur, seuls présents dans l'export, et la liste ne quitte pas le téléphone.
Sans export, taper un nom d'utilisateur exact (ou `@nom`) propose d'ouvrir ce compte.

### Spotify

Titres, artistes et albums, plus les playlists, titres aimés et artistes suivis du compte.
Spotify demande à chacun de créer son propre accès, avec un compte **Premium** :

1. **Chercher aussi dans > Spotify** : copier l'adresse de retour (`rawos-login://callback`).
2. **Créer mon accès** : sur la page de Spotify, un nom au choix, l'adresse dans *Redirect URI*, cocher *Web API*.
3. Copier le *Client ID*, revenir et le coller, puis accepter la connexion. À refaire tous les six mois.

Sans connexion, le bouton **Spotify ↗** sous les résultats lance la même recherche dans l'app Spotify.

## Installer

Android 8.0 ou plus. Installer `app-release.apk`, ouvrir RawOs, toucher l'app RawOs > **Accueil** > **Launcher par défaut**.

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
| `HomeView.kt` | Pages et leurs ressorts, dock, glisser-déposer |
| `Frames.kt` | Cadres : apps, tiroirs, horloge, date, batterie |
| `Drawer.kt` | Tiroir ouvert |
| `Console.kt`, `Pieces.kt` | Réglages : onglets, aperçu, interrupteurs, vague de carrés |
| `Bubble.kt` | Menu d'une app |
| `Skin.kt`, `Palette.kt` | Couleurs, polices, mouvements ; choix de la couleur secondaire |
| `MementoActivity.kt`, `MementoGrid.kt`, `Life.kt`, `Wheel.kt` | Memento mori : écran, grille, calcul des semaines, molettes |
| `Tasks.kt`, `TorchView.kt`, `TaskForm.kt`, `Flame.kt` | TASK : page, torche et calendrier, création, dessin du feu |
| `Task.kt`, `TaskAlarm.kt` | TASK : règles des séries, enregistrement, rappels |
| `Plate.kt` | Relief des cadres |
| `SearchPanel.kt`, `Results.kt`, `Glyph.kt` | Recherche : panneau, cartes de résultats, pictogrammes |
| `Flow.kt` | Listes dont le contenu change en douceur |
| `Finder.kt`, `Smart.kt` | Sources de la recherche, calculs, dates et habitudes |
| `Instagram.kt`, `Spotify.kt`, `LoginActivity.kt` | Comptes reliés |
| `BootView.kt`, `Chime.kt` | Animation et son de lancement |
| `Apps.kt`, `Icons.kt` | Liste des apps ; toute icône ramenée à un carré plein avec un logo de taille commune |
| `Symbols.kt` | Icônes Google pour les apps de base de tous les constructeurs |
| `Logic.kt` | Tri de la recherche, pages de l'accueil, détection de la rotation |

Polices : [Doto](https://github.com/oliverlalan/Doto) et [Martian Mono](https://github.com/evilmartians/mono), licence OFL (voir `licenses/`).
Icônes des apps de base : [Material Symbols](https://github.com/google/material-design-icons) de Google, licence Apache 2.0 (voir `licenses/`).
RawOs n'est pas affilié à Nothing Technology, Google, Instagram ni Spotify.
