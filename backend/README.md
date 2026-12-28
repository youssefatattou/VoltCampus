# Supervision et commandes • Spring Boot

Le module Java 21 interroge la [passerelle Leshan](../iot/README.md), stocke les mesures dans PostgreSQL, calcule les consignes et transmet les commandes aux objets simulés. Un second traitement appelle le [service de prévision](../prediction/README.md) indépendamment de la collecte.

## Démarrage

Pour lancer tout le système, suivre le [guide du projet](../README.md). Pour travailler sur ce module seul, utiliser un JDK 21, Maven 3.9 et une base PostgreSQL 16 accessible. Le compte de la base doit pouvoir créer les tables dans son schéma. Démarrer aussi les modules IoT et prédiction pour obtenir les mesures et les estimations.

```sh
mvn clean package
java -jar target/backend.jar
```

Les tests de `mvn test` sont autonomes. Ils vérifient les seuils et temporisations, les arbitrages de puissance, l'historique de démarrage, le maintien des commandes, le rejet des erreurs, la validation HTTP et la péremption des prévisions.

| Variable | Valeur locale par défaut | Fonction |
| --- | --- | --- |
| `SERVER_PORT` | `8088` | Port HTTP du backend |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/campus` | Base PostgreSQL |
| `SPRING_DATASOURCE_USERNAME` | `campus` | Utilisateur local |
| `SPRING_DATASOURCE_PASSWORD` | `campus` | Mot de passe de démonstration locale |
| `IOT_URL` | `http://localhost:8090` | Passerelle |
| `PREDICTION_URL` | `http://localhost:8010` | FastAPI |
| `POLL_MS` | `5000` | Délai entre deux collectes en millisecondes |
| `SEED_HISTORY` | `true` | Création d'un historique de départ sur base vide |

Compose redéfinit les adresses et le mot de passe du réseau interne. L'API HTTP est destinée à une simulation locale et ne propose aucune authentification. Garder le service sur un réseau privé.

## Parcours d'une mesure

Le backend lit les salles accessibles, enregistre un instantané **avant** les éventuelles commandes, puis applique les règles. Le retour d'une commande contient les valeurs relues via CoAP. Le tableau de bord présente ces valeurs immédiatement, alors que l'historique attend la prochaine collecte.

[Le schéma SQL](src/main/resources/schema.sql) contient trois tables. `measurement` conserve les capteurs, les deux états observés et la provenance. `settings` mémorise les quatre seuils. `manual_control` conserve les consignes manuelles jusqu'au retour explicite en mode automatique, y compris après redémarrage. Les temporisations de vacance et de délestage sont en mémoire et recommencent au redémarrage du backend.

Sur une base vide, `SEED_HISTORY=true` insère 40 320 mesures de démonstration, soit 14 jours à 5 minutes pour 10 salles. La génération utilise une graine fixe et un emploi du temps en heure de Paris. Les mesures issues ensuite de la passerelle proviennent du simulateur accéléré. Pour démarrer sans amorçage, utiliser `SEED_HISTORY=false` **avant le premier démarrage** sur une base vide. Cette option n'efface jamais les lignes existantes. Pour isoler les données reçues de Leshan depuis `psql`, utiliser par exemple cette requête.

```sql
SELECT room_id, count(*) AS mesures, round(avg(power_w)::numeric, 1) AS moyenne_w
FROM measurement
WHERE NOT synthetic
GROUP BY room_id
ORDER BY room_id;
```

### Règles automatiques

| Réglage entier | Défaut | Intervalle | Effet |
| --- | --- | --- | --- |
| `vacancySeconds` | 60 | 0 à 3 600 s | Arrêt des deux équipements après une vacance continue. Une réoccupation annule le délai. |
| `temperatureC` | 25 | 18 à 30 °C | Climatisation dès la consigne en salle occupée, arrêt à 1 °C en dessous. |
| `minLux` | 300 | 50 à 1 000 lx | Éclairage sous le seuil en salle occupée, extinction 50 lx au-dessus. |
| `peakW` | 8 000 | 1 000 à 20 000 W | Déclenchement du délestage si la prévision dépasse ce seuil. |

Chaque minute, la base fournit les créneaux de cinq minutes des quatorze derniers jours. Au moins 576 créneaux sont nécessaires pour interroger le modèle. Sans prévision valide, le système poursuit la régulation classique. Une estimation a une durée de validité de 150 secondes.

Le [régulateur](src/main/java/fr/campus/energy/Regulator.java) divise l'excédent prévu par les 1 450 W d'un climatiseur et arrondit au supérieur. Il maintient les pauses admissibles et choisit ensuite les salles occupées les plus fraîches en mode automatique avec une demande de froid. Il réévalue la situation à chaque collecte. La pause prend fin si le risque disparaît, si la température atteint la consigne augmentée de 1,5 °C ou après 120 secondes. Une période de récupération de 180 secondes protège la salle contre un nouveau report. Ces règles privilégient le confort et peuvent laisser subsister un dépassement.

Le mode manuel impose les deux états, même en salle vide ou lors d'un pic. Repasser en mode automatique pour réactiver toutes les règles.

## API de démonstration

Pour une instance locale du backend, utiliser la première ligne ci-dessous. Avec les paramètres Compose par défaut, remplacer la base par `http://127.0.0.1:4200/api`. Les appels PUT renvoient HTTP 204 sans corps en cas de succès.

```sh
base=http://127.0.0.1:8088/api
curl "$base/health"
curl "$base/dashboard"
curl "$base/history?hours=24"
curl "$base/history?hours=6&roomId=1"

curl -i -X PUT "$base/rooms/1" -H 'Content-Type: application/json' \
  -d '{"mode":"MANUAL","light":true,"ac":false}'
curl -i -X PUT "$base/rooms/1" -H 'Content-Type: application/json' \
  -d '{"mode":"AUTO","light":false,"ac":false}'
curl -i -X PUT "$base/settings" -H 'Content-Type: application/json' \
  -d '{"vacancySeconds":60,"temperatureC":25,"minLux":300,"peakW":8000}'
```

- `GET /api/health` vérifie la disponibilité du backend et de la base. La disponibilité des salles et du modèle s'observe dans `/api/dashboard`.
- `GET /api/dashboard` regroupe le dernier instant de collecte UTC, les dix salles, les réglages, la prévision éventuelle et la date de la dernière mesure d'amorçage (`seededUntil`). Ignorer les valeurs des salles avec `online=false`. Le champ `deferred` indique un report effectivement appliqué.
- `GET /api/history` accepte `hours` égal à 1, 6, 12, 24 ou 168, et éventuellement `roomId` de 1 à 10. Les points sont présentés par ordre chronologique, en UTC. Pour le bâtiment, seules les lectures des dix salles réunies sont retenues. Les puissances sont additionnées et les valeurs d'éclairement et de température sont moyennées. Le service calcule ensuite les moyennes temporelles sur 30 secondes pour 1 h, 5 minutes de 6 à 24 h et 1 heure pour 168 h. Le nombre moyen de salles occupées est arrondi à l'entier le plus proche. Aucun créneau absent n'est inventé.
- `PUT /api/rooms/{id}` requiert les trois champs. En mode `AUTO`, les deux booléens sont ignorés au profit des règles. Une commande manuelle est mémorisée uniquement après confirmation des actionneurs.
- `PUT /api/settings` requiert les quatre valeurs entières dans les intervalles indiqués. La politique mise à jour s'applique au prochain cycle.

Le service signale les requêtes invalides avec HTTP 400, les identifiants inconnus avec 404, les confirmations IoT manquantes avec 502 et les salles inaccessibles avec 503. La simulation utilise un seul backend. Pour une exploitation prolongée, prévoir une politique de rétention ou d'agrégation des mesures brutes, qui représentent environ 173 000 lignes par jour à cinq secondes d'intervalle.
