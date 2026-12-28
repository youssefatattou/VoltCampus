# Prévoir la puissance moyenne de la prochaine heure

Le service reçoit l'historique du bâtiment depuis Spring Boot. Il renvoie une estimation en watts et l'erreur absolue moyenne de validation (MAE). Le backend compare l'estimation au seuil de puissance et décide du report éventuel des climatiseurs.

## Démarrage local

Docker Compose lance normalement ce module sur le port interne 8000. Pour le tester seul, depuis ce dossier avec Python 3.12, exécuter les commandes suivantes.

```sh
python3 -m venv .venv
. .venv/bin/activate
python -m pip install -r requirements-dev.txt
python -m unittest -v
python -m uvicorn main:app --host 127.0.0.1 --port 8010
```

L'API expose [le contrôle de disponibilité](http://127.0.0.1:8010/health) et [la documentation OpenAPI](http://127.0.0.1:8010/docs). Le statut de disponibilité confirme que le service répond. L'entraînement démarre à la réception de l'historique.

## Données reçues par `POST /predict`

Le corps JSON contient un tableau `samples`. Chaque objet décrit un créneau du bâtiment entier.

| Champ | Valeur attendue |
| --- | --- |
| `at` | Début du créneau, horodaté avec décalage UTC, par exemple `2026-05-11T01:00:00Z` |
| `powerW` | Puissance totale moyenne en W, entre 0 et 1 000 000 |
| `occupied` | Nombre de salles occupées, entre 0 et 10. La valeur peut être une moyenne |
| `temperature` | Température intérieure moyenne en °C, entre −50 et 100 |
| `lux` | Éclairement moyen en lux, entre 0 et 250 000 |

Le service trie les mesures par date et conserve la plus récente de chaque tranche de cinq minutes. La requête admet jusqu'à 8 928 lignes, soit 31 jours à ce pas. Il faut au moins 576 tranches distinctes (48 heures de mesures) et 288 exemples dont l'heure suivante est complète. Une entrée invalide ou trop courte entraîne une réponse HTTP 422. Les créneaux manquants ne sont jamais complétés avec des données futures.

### Essai reproductible

Dans un autre terminal, lancer cet exemple avec le même environnement virtuel. Un profil constant de 1 270 W permet de vérifier les unités et le comptage des exemples.

```sh
python - <<'PY'
from datetime import datetime, timedelta, timezone
import httpx

start = datetime(2026, 5, 11, tzinfo=timezone.utc)
samples = [
    dict(at=(start + timedelta(minutes=5*i)).isoformat(),
         powerW=1270, occupied=4, temperature=22, lux=300)
    for i in range(576)
]
response = httpx.post("http://127.0.0.1:8010/predict",
                      json={"samples": samples}, timeout=15)
response.raise_for_status()
print(response.json())
PY
```

La réponse attendue pour cette série artificielle est `{"powerW": 1270.0, "maeW": 0.0, "trainingRows": 563}`. Cette erreur nulle résulte du profil constant. Elle ne mesure pas la qualité de prédiction sur un bâtiment en activité.

## Apprentissage et validation

1. Le créneau courant **t** peut être incomplet. Il sert à prévoir les douze créneaux suivants. L'heure couverte commence donc au début du prochain créneau de cinq minutes.
2. Pour chaque origine historique **i**, la cible vaut `(P[i+1] + … + P[i+12]) / 12`. Les douze mesures futures doivent être consécutives et déjà achevées. Dans l'exemple, on retire le créneau courant et douze origines en fin de série, d'où 563 exemples.
3. Chaque entrée inclut les quatre mesures, la puissance moyenne sur les 15 et 60 dernières minutes, l'occupation moyenne sur 60 minutes, l'heure sous forme de sinus et cosinus, le jour de semaine et l'indicateur de week-end. Les moyennes portent sur les observations disponibles dans les fenêtres passées, créneau de départ inclus. Le fuseau de calendrier est `Europe/Paris`, configurable avec `CAMPUS_TZ`.
4. Le modèle est un `RandomForestRegressor` de 64 arbres, de profondeur maximale 13, avec au moins trois exemples par feuille et une graine fixe. La validation porte sur les 20 % d'exemples les plus récents. Toute cible d'entraînement atteignant cette période est retirée. La MAE est la moyenne de `|puissance prévue − puissance observée|` sur cette période.
5. Le modèle est réentraîné sur tous les exemples valides. Le cache conserve en mémoire la dernière forêt en fonction des observations complètes. Une mise à jour du seul créneau en cours déclenche une nouvelle prévision avec la même forêt. Tout changement de l'historique clos provoque un nouvel entraînement.

**Interprétation.** `powerW` désigne une puissance moyenne à venir. Un pic de quelques secondes peut donc passer inaperçu. `maeW` mesure l'écart historique moyen en watts et ne fournit aucune garantie sur l'heure suivante. Si l'historique inclut les données de démonstration, cette évaluation porte en partie ou en totalité sur des simulations. Une validation sur des mesures indépendantes est nécessaire avant un usage réel.
