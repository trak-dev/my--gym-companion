# My Gym Companion

Application Android native, simple et légère, pour suivre un programme push / pull / legs.

- Trois onglets en bas de l'écran : **Push**, **Pull**, **Legs**.
- Pour chaque exercice : séries × répétitions, charge utilisée à la séance précédente, charge du jour.
- Après la dernière série, un choix **baisser / garder / monter** ; il est rappelé par une icône à la séance suivante.
- Programme saisi dans l'application (mode édition) ou importé depuis un fichier JSON.
- Aucune permission, aucun accès réseau, aucune dépendance à un service : tout reste sur le téléphone.

## Format d'import (JSON)

Menu ⋮ → « Importer un programme (JSON) ». Un exemple complet est dans
[`examples/programme-ppl.json`](examples/programme-ppl.json).

```json
{
  "version": 1,
  "push": [
    { "name": "Développé couché", "sets": 4, "reps": "6-8", "weight": 60, "step": 2.5 }
  ],
  "pull": [],
  "legs": []
}
```

| Clé      | Obligatoire | Description                                                        |
|----------|-------------|--------------------------------------------------------------------|
| `name`   | oui         | Nom de l'exercice (60 caractères max).                             |
| `sets`   | oui         | Nombre de séries, de 1 à 20.                                       |
| `reps`   | oui         | Texte libre : `"8"`, `"8-12"`, `"AMRAP"`, `"30 s"` (20 car. max).  |
| `weight` | non         | Charge de départ en kg (0 à 1000).                                 |
| `step`   | non         | Incrément des boutons − / + en kg (0,25 à 50 ; 2,5 par défaut).    |

L'import remplace les trois séances ; une séance absente du fichier est vidée. Un exercice qui porte
le même nom qu'un exercice existant (sans tenir compte de la casse ni des espaces) conserve son
historique, et sa charge reste celle de sa dernière séance : `weight` ne sert qu'aux exercices sans
historique. Les autres exercices existants sont supprimés avec leur historique ; l'application les
liste avant de confirmer. Le fichier est validé en entier avant d'être appliqué : à la moindre erreur,
rien n'est modifié et les erreurs sont listées.
« Exporter le programme » produit un fichier au même format, avec la dernière charge utilisée.

## Compiler et installer

Prérequis : JDK 21 et SDK Android (plateforme 37, build-tools 36.0.0), `adb`, téléphone en débogage USB.

```sh
export JAVA_HOME=~/.jdks/temurin-21
./gradlew :core:test :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

La version release est signée si un fichier `keystore.properties` (ignoré par git) existe à la racine :

```properties
storeFile=/chemin/vers/le/keystore.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Conserver ce keystore : sans lui, impossible de mettre à jour l'application sans la désinstaller.

## Organisation du code

- `core/` — Kotlin pur, sans dépendance Android : modèle, logique de séance, import/export JSON,
  persistance (un fichier JSON, écritures atomiques). Couvert par des tests unitaires.
- `app/` — interface Jetpack Compose (Material 3), une seule activité, un `ViewModel`.

Les données vivent dans `files/gym.json`, dans le stockage privé de l'application, et sont incluses
dans la sauvegarde Android (cloud chiffré et transfert d'appareil).
