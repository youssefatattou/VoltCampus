# VoltCampus

**Gestion énergétique d’un bâtiment universitaire de dix salles · Projet IoT en simulation**

Le tableau de bord permet de suivre la puissance, la présence, la température et la luminosité. Un clic sur une salle donne accès aux deux équipements. La prévision horaire intervient dans le report des climatiseurs lorsque la température le permet.

![Tableau de bord pendant une simulation](docs/apercu.png)

## Démarrer en local

Installer Docker avec **Docker Compose v2.24.4 ou plus récent** (Docker Desktop sous Windows ou macOS, conteneurs Linux). Prévoir un accès Internet au premier lancement pour les images et les paquets Python. Aucune installation de Java, Node ou Python sur l’hôte n’est nécessaire pour lancer la simulation.

1. Décompresser l’archive entière. Ouvrir un terminal dans le dossier `campus-energie`, qui contient `compose.yaml`.
2. Lancer les cinq services.

```sh
docker compose up --build -d
```

3. Ouvrir **[http://localhost:4200](http://localhost:4200)**. Attendre la connexion des dix salles puis la première prévision, qui peut prendre une minute. L’interface demande les données toutes les cinq secondes.

```sh
docker compose ps
docker compose logs --tail=50 backend iot prediction
docker compose down
```

La dernière commande arrête la démonstration. Le volume PostgreSQL conserve les relevés, les réglages et les commandes manuelles. Pour reprendre, utiliser `docker compose up -d`. Le service de base de données n’est pas publié sur l’hôte.

**Deux modes de construction.** Par défaut, Compose charge aussi `compose.override.yaml`. Le dossier `pret/` contient les exécutables Java 21 et l’interface Angular compilée pour accélérer le premier lancement. Ce mode construit le service Python. Après une modification de Java ou d’Angular, reconstruire le projet à partir des sources avec la commande ci-dessous, qui ignore la surcharge. Conserver ensuite l’option `-f compose.yaml` pour les relances dans ce mode.

```sh
docker compose -f compose.yaml up --build -d
```

Les sources Java, Angular et Python ont été compilées ou testées séparément. Les essais des cinq services ensemble ont utilisé les exécutables fournis. L’espace du poste de test a limité la construction multiétage Docker à partir des sources.

## Démonstration en cinq étapes

1. **Observer.** Repérer les salles vertes sur le plan. Changer la fenêtre du graphique et survoler la courbe. La carte de puissance indique l’instant présent, la courbe affiche des moyennes et la carte de prévision couvre l’heure suivante.
2. **Commander.** Ouvrir une salle, basculer l’éclairage puis la climatisation. Les ordres sont confirmés par une relecture CoAP. L’état manuel persiste pour les deux appareils. Cliquer sur **Automatique** pour réactiver les règles.
3. **Tester la vacance.** Dans **Paramètres**, noter les réglages, réduire à zéro le délai après départ et enregistrer. Vérifier au prochain cycle qu’une salle libre en mode automatique éteint ses deux équipements.
4. **Tester un pic.** Avec une prévision supérieure à 1 kW, régler temporairement le seuil à 1 000 W. Observer l’alerte et, si une salle est éligible, la mention **Différée**. La température, le mode et le repos obligatoire entre deux reports peuvent empêcher un report. Rétablir les réglages de départ. Les valeurs initiales sont 60 s, 25 °C, 300 lx et 8 000 W.
5. **Analyser.** Ouvrir **Historique**, choisir une salle ou le bâtiment, puis une période. Le CSV exporté contient tous les intervalles du filtre. Les dates du CSV sont en UTC, celles de l’écran utilisent l’heure du navigateur. La page **Salles** exporte l’état instantané filtré.

## Architecture

| Dossier | Rôle | Échanges internes |
| --- | --- | --- |
| [iot](iot/README.md) | Dix clients et serveur Eclipse Leshan en Java 21 | Observe, Write et Read en LwM2M sur CoAP/UDP, puis HTTP sur 8090 |
| [backend](backend/README.md) | Spring Boot, boucle de décision et API | HTTP sur 8088, agrégations en SQL |
| [Schéma PostgreSQL](backend/src/main/resources/schema.sql) | Historique, paramètres et consignes | PostgreSQL 16 sur 5432 |
| [prediction](prediction/README.md) | FastAPI et Random Forest de scikit-learn | POST /predict sur 8000 |
| [frontend](frontend/src) | Angular 20, Nginx et interface en français | Point d’entrée sur 4200, requêtes /api relayées vers Spring Boot |

Les dix clients et le serveur Leshan résident dans la même JVM. Chaque client a son port UDP local, notifie son objet toutes les trois secondes et accepte les écritures sur les deux ressources d’actionneur. Les simulations continuent sans navigateur ouvert. Le [rapport technique](docs/Rapport-VoltCampus.pdf) présente les échanges, les règles et les résultats.

## Origine des données et évaluation

Sur base vide, le système crée 14 jours de mesures synthétiques avec des horaires de cours, soit 40 320 lignes avant agrégation. Le simulateur en direct utilise ensuite des cycles accélérés pour rendre les transitions observables en quelques minutes. Le décalage entre ces deux régimes peut affecter les prévisions. En particulier, une hausse instantanée peut coexister avec une prévision moyenne plus basse. Aucune économie réelle d’énergie n’a été mesurée.

Pour partir sans données d’amorçage, copier `.env.example` dans `.env` et fixer `SEED_HISTORY=false` avant le premier lancement. Sur une installation existante, utiliser un nouveau projet Compose avec `docker compose -p campus-vide up --build -d` après avoir arrêté l’ancien. Les volumes sont distincts. L’entraînement exige au moins 576 créneaux de cinq minutes et 288 fenêtres complètes. Le modèle n’émettra donc pas immédiatement de prévision.

Le [jeu de validation](docs/echantillon.csv) est un extrait figé de 4 032 créneaux **entièrement simulés**, obtenu avec [cette requête](docs/echantillon.sql). La colonne slot représente le nombre de tranches de cinq minutes écoulées depuis l’époque Unix. Les autres colonnes contiennent la puissance totale en watts, le nombre de salles occupées, la température moyenne et l’éclairement moyen. Sur 804 origines de validation, la MAE atteint **608,40 W** pour la forêt, contre **998,66 W** pour la persistance de la puissance courante. La différence de 39,08 % porte sur l’erreur de prévision de cet extrait. Le tableau de bord recalcule la MAE sur une fenêtre glissante différente.

Depuis la racine, avec Python 3 sur l’hôte et Docker Compose en marche, cette commande reproduit la comparaison avec les bibliothèques du conteneur et vérifie [les résultats](docs/evaluation.json).

```sh
python3 tests/evaluation_docker.py
```

Autre possibilité avec Python 3.12 et les dépendances de `prediction/requirements.txt` installées dans un environnement virtuel, exécuter `python3 prediction/evaluer.py`.

## Tests et développement

- **IoT et backend** · Avec Java 21 et Maven 3.9, exécuter `mvn test` dans chacun des deux dossiers. Les tests IoT utilisent des ports locaux libres.
- **Prévision** · Dans `prediction/`, installer `requirements-dev.txt` et lancer `python -m unittest -v`. Les tests couvrent notamment les données manquantes, la validation chronologique, l’API et le cache.
- **Interface** · Dans `frontend/`, avec Node 22.12+ ou Node 24, lancer `npm ci` puis `npm run build`. Pour développer avec `npm start`, lancer le backend séparément sur 8088 et libérer le port 4200. Le proxy local est défini dans `proxy.conf.json`.
- **Parcours navigateur** · Sur une instance de démonstration locale amorcée avec prévision disponible, ce scénario modifie temporairement la salle 01 et le seuil, puis restaure les valeurs. Prévoir un environnement Python avec Playwright.

```sh
python3 -m pip install playwright
python3 -m playwright install chromium
python3 tests/parcours.py
```

Les variables facultatives `CAMPUS_URL`, `CHROMIUM_PATH` et `CAPTURES` précisent respectivement l’URL locale, le navigateur et le dossier de captures. Les tests ne doivent pas piloter une installation réelle.

## Dépannage et limites

- **Port occupé** · Définir `PORT=4300` dans `.env`, relancer Compose puis ouvrir le port choisi. Conserver `BIND_ADDRESS=127.0.0.1` pour un usage local.
- **Erreur 502 au lancement** · Nginx peut être prêt avant Spring Boot. Vérifier [la santé de l’API](http://localhost:4200/api/health) et les journaux si l’erreur persiste.
- **Aucune prévision** · Vérifier la densité de l’historique et les journaux de `prediction`. L’automatisation ordinaire reste disponible sans modèle.
- **Salles non connectées** · Consulter `docker compose logs iot`. Les inscriptions et les abonnements sont renouvelés après une interruption. Une mesure absente ne vaut pas zéro.
- **Sécurité et stockage** · Cette simulation locale ne comporte pas d’authentification et réserve LwM2M NoSec à la boucle locale. Ne pas exposer les commandes sur Internet. Prévoir chiffrement, authentification, gestion des droits et rétention des données avant tout déploiement réel. Arrêter la simulation après usage pour limiter le volume de mesures.

Les licences du paquet web compilé sont dans [pret/3rdpartylicenses.txt](pret/3rdpartylicenses.txt). Les dépendances Java, Python et JavaScript sont précisées dans les fichiers Maven, requirements et package-lock.
