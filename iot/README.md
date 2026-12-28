# Objets connectés et passerelle Eclipse Leshan

Le processus Java 21 réunit dix clients Leshan, nommés `salle-1` à `salle-10`, et un serveur Leshan. Chaque client utilise son propre port UDP sur la boucle locale et enregistre ses objets auprès de `coap://127.0.0.1:5683`. Les clients et le serveur partagent une JVM pour simplifier le déploiement. Les mesures et les ordres circulent bien sur le réseau via LwM2M / CoAP / UDP.

## Essai indépendant

Avec le JDK 21 et Maven 3.9, depuis ce dossier, exécuter les commandes suivantes.

```sh
mvn clean package
java -jar target/iot.jar
```

Le premier appel compile le module et lance les tests. Dans un autre terminal, après quelques secondes, vérifier que `connected` vaut 10 et observer les changements d'une lecture à l'autre.

```sh
curl http://127.0.0.1:8090/health
curl http://127.0.0.1:8090/devices
curl -X PUT http://127.0.0.1:8090/devices/1 \
  -H 'Content-Type: application/json' \
  -d '{"light":true,"ac":false}'
```

L'appel PUT renvoie la salle après confirmation des deux actionneurs. En présence du backend, son automate peut modifier les états au prochain cycle. Utiliser le mode manuel de l'interface pour maintenir une consigne.

Dans Docker Compose, l'API interne utilise `http://iot:8090` et reste accessible aux autres services. Pour vérifier les enregistrements depuis la racine du projet, exécuter `docker compose logs iot`. Une ligne « Observation de salle-N » signale chaque abonnement.

## Parcours d'une mesure

1. Le client déclare les objets standard Security (0), Server (1), Device (3) et l'objet expérimental Salle (33000), instance unique 0.
2. Le serveur s'abonne à `/33000/0` avec **Observe**. Toutes les trois secondes, le client recalcule les capteurs et envoie une notification. La révision protège la dernière valeur contre les notifications retardées.
3. La passerelle propose à Spring Boot les mesures des clients enregistrés reçues depuis moins de dix secondes. Elle renouvelle les abonnements manquants ou périmés.
4. Pour chaque commande, le serveur transmet les deux états dans une seule opération **Write / Update**. Le client valide les valeurs avant de modifier les actionneurs. Le serveur vérifie l'acquittement puis relit l'instance avec **Read**. Un délai dépassé ou un écart entraîne un code HTTP 502. Une commande JSON invalide ou incomplète entraîne un code 400.

| Ressource de /33000/0 | Sens | Type et unité | Champ HTTP |
| --- | --- | --- | --- |
| 0 | Lecture | Présence, booléen | `occupied` |
| 1 | Lecture | Température, °C | `temperature` |
| 2 | Lecture | Éclairement naturel, lux | `lux` |
| 3 | Lecture | Puissance instantanée, W | `powerW` |
| 4 | Lecture et écriture | Éclairage, booléen | `light` |
| 5 | Lecture et écriture | Climatisation, booléen | `ac` |
| 6 | Lecture | Révision, entier croissant | Interne |

La passerelle associe l'identifiant `id` au numéro du client. Le modèle des ressources est défini dans [Room.java](src/main/java/fr/campus/iot/Room.java). Les abonnements et les confirmations de commande se trouvent dans [Campus.java](src/main/java/fr/campus/iot/Campus.java).

## Hypothèses de démonstration

Chaque salle suit un cycle accéléré de 138 secondes occupées et 72 secondes libres. Les départs sont décalés de 21 secondes entre salles. Six ou sept salles sont donc occupées à tout moment. La lumière naturelle évolue entre 70 et 600 lux. La puissance de veille est de 60 W avec une oscillation de 5 W. La présence ajoute 180 W pour les équipements des usagers, les luminaires ajoutent 180 W et le climatiseur 1 450 W.

La température évolue à chaque pas de 3,5 % de l'écart vers une température d'équilibre, avec des limites de 20 et 30 °C. L'occupation, l'ensoleillement et les luminaires augmentent cet équilibre. La climatisation le réduit de 12 °C. Ces paramètres rendent l'effet d'une commande visible en quelques secondes. Ils décrivent une simulation pédagogique sans étalonnage sur un bâtiment réel.

## Vérification et limites

`mvn test` vérifie les bornes des capteurs, la variation de puissance, le refroidissement et le rejet des écritures invalides. Le test d'intégration ouvre des ports libres et fait communiquer dix clients et un serveur. Il vérifie une notification périodique, la commande HTTP, la relecture CoAP et les erreurs de saisie.

Le mode LwM2M NoSec est limité à la boucle locale. La passerelle HTTP écoute sur toutes les interfaces au port 8090 et ne comporte aucune authentification. Conserver ce port sur un réseau privé isolé. Avant toute utilisation sur un bâtiment réel, prévoir DTLS, une identité par objet, un contrôle d'accès aux commandes et une validation des paramètres thermiques sur site.
