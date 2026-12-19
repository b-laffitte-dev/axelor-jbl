# JBL Atelier — V1 (Axelor Open Platform)

Application AOP/AOS pour un **atelier de réparation de matériel de jardinage**
(tondeuses, tronçonneuses, débroussailleuses, motoculteurs, taille-haies...).

Cible : **Axelor Open Platform 8.2.6** (plugin Gradle `com.axelor.app` 8.2.6, Java 21, Tomcat 10.1 / Jakarta EE 10)
+ modules publiés **AOS 9.2.1** (`com.axelor.apps:axelor-*:9.2.1`, construits sur AOP 8.2).

> **Migration AOP 10.0 — bloquée sans licence commerciale.** AOP 10.0 (release 2026-10-23)
> est une édition unique sous licence Axelor (Guardian) : le plugin Gradle `com.axelor.app`
> et les artifacts AOS 10.x ne sont PAS publiés sur le dépôt public `maven-public`, mais sur
> `https://repository.axelor.com/nexus/repository/maven-enterprise/` (credentials requis).
> Dernières versions open source disponibles : plugin **8.2.6**, AOS **9.2.1** (9.2.2-SNAPSHOT en dev).
>
> **Pour migrer en 10.0 avec une licence Guardian :**
> 1. Décommenter le dépôt `maven-enterprise` dans `settings.gradle` et renseigner
>    `axelorMavenUsername` / `axelorMavenPassword` (gradle.properties ou `-P...`).
> 2. `settings.gradle` : `id 'com.axelor.app' version '10.0.+'`
> 3. `gradle.properties` : `axelorBaseVersion = 10.0.+` (AOS 10.x construit sur AOP 10.0)
> 4. XSD XML : passer en `_10.0.xsd` (domain-models, object-views, data-import, data-queries)
> 5. `./gradlew generateCode` puis `./gradlew build` — corriger les breaking changes
>    (voir `docs.axelor.com/adk/10.0` : générateur de code en merge, Hibernate 6.6 /
>    Jakarta Persistence 3.1, nouveaux événements d'auth tracés).
> Le bloc commenté dans `settings.gradle` est prêt à l'emploi.

## V1 : on ne réinvente plus la roue

Le module ne contient plus que le **cœur métier atelier** (`JblRepairOrder` + `JblRepairLine`) ;
Le module ne dépend que d'**axelor-base** — devis, factures et mouvements de stock sont des entités custom JBL :

| Objet | Source | Entité |
|---|---|---|
| Fichier client / fournisseur | axelor-base | `Partner` (`isCustomer` / `isSupplier`) |
| Pièces détachées | axelor-base | `Product` (`productTypeSelect = 'storable'`) |
| Société / utilisateur | axelor-base | `Company` / `User` |
| Matériel client | **JBL (custom)** | `JblEquipment` (code séquentiel `MAT-00001`, marque, modèle, n° série, client) |
| Devis | **JBL (custom)** | `JblQuotation` + `JblQuotationLine` (code `DEV-00001`, totaux HT/TVA/TTC calculés par le service) |
| Facture | **JBL (custom)** | `JblInvoice` + `JblInvoiceLine` (code `FAC-00001`, totaux HT/TVA/TTC calculés par le service) |
| Mouvement de stock interne | **JBL (custom)** | `JblStockMove` + `JblStockMoveLine` (code `MVT-00001`, entrée/sortie) |
| Niveau de stock courant | **JBL (custom)** | `JblStockLevel` (produit + société → quantité en stock) |
| Numérotation | axelor-base | `MetaSequence` (data-init) : `jbl.repair.order.seq` → `OR-`, `jbl.equipment.seq` → `MAT-`, `jbl.quotation.seq` → `DEV-`, `jbl.invoice.seq` → `FAC-`, `jbl.stock.move.seq` → `MVT-` |
| Fiche d'ordre de réparation | **JBL (custom)** | `JblRepairOrder` + `JblRepairLine`, liés à `JblEquipment`, `JblQuotation`, `JblInvoice`, `JblStockMove` |

**Module AOS embarqué (unique)** : `axelor-base` uniquement. `axelor-sale`, `axelor-account`, `axelor-stock`, `axelor-purchase`, `axelor-intervention`, `axelor-supplychain` sont tous retirés du classpath.

> Piège data-init : les `importId` des CSV (`jbl_permissions.csv`, `jbl_meta_sequence.csv`)
> doivent être uniques **dans toute la table** (contrainte `uk_...` sur `import_id`) —
> ceux des modules AOS occupent déjà 1..N, utiliser des valeurs hautes (ex: 9101+).

**App Management** : le module déclare une app `jbl` via `src/main/resources/apps/jbl.yml`
(mécanisme natif AOS, chargé par `AppService` à chaque boot — contrairement au data-init qui
ne se joue qu'au premier démarrage). L'app apparaît en carte dans *Administration → Application
Config → Apps management* (filtre `isCustom = null OR ...` ; on ne touche pas `isCustom`).
`modules: axelor-jbl` rattache les menus du module à l'app, et **`active: true`** est obligatoire :
AOP masque les menus dont le module appartient à une app inactive — sans `active: true`, le menu
« Atelier JBL » disparaît au boot. Image : `apps/img/app-jbl.png`.
- **Ne pas mettre `top="true"` sur un menuitem en AOP 8.2** : le XSD 8.2 (`MenuItem`) n'a pas cet
  attribut (apparu en 10.0) — un attribut invalide fait rejeter tout le fichier `Menus.xml` au
  chargement et aucun menu du module n'est créé. Un menu sans `parent` est déjà top-level.
Vérification en base : `SELECT code, name, active, modules FROM studio_app WHERE code = 'jbl';`
et `SELECT name, hidden, module FROM meta_menu WHERE name LIKE 'menu-jbl%';`

### Workflow d'un ordre de réparation

`OR : Brouillon → Réparation en cours → Terminée → Facturée` (ou `Annulée`)

1. **Créer l'OR** (client + matériel `JblEquipment` + lignes pièce/main d'œuvre/forfait) ; le n° `OR-00001`
   est posé automatiquement par la `MetaSequence` AOP.
2. Bouton **« Générer un devis »** : crée un `JblQuotation` (lignes copiées de l'OR, totaux HT/TVA/TTC
   calculés par `RepairOrderServiceImpl`).
3. **Démarrer la réparation** : statut « en cours ».
4. **Terminer** : consomme automatiquement les pièces détachées via un `JblStockMove` de sortie
   (magasin atelier → atelier), **réalisé** par `JblStockService.realize()` : les niveaux
   `JblStockLevel` sont décrémentés, avec blocage si stock insuffisant.

### Gestion de stock (100 % custom, sans axelor-stock)

- **Niveaux de stock** (*Atelier JBL → Stock → Niveaux de stock*) : `JblStockLevel`, un par
  produit et par société, quantité courante.
- **Mouvements de stock** (*Stock → Mouvements de stock*) : `JblStockMove` en brouillon, de type
  **Entrée** (réception fournisseur, +) ou **Sortie** (consommation, −). Bouton **« Réaliser le
  mouvement »** : applique l'impact sur les `JblStockLevel` et passe le mouvement en « Réalisé ».
  En sortie, si le stock est insuffisant, une exception bloque la réalisation.
- La consommation des pièces à la terminaison de l'OR passe par le même mécanisme
  (`RepairOrderServiceImpl.complete` → `JblStockService.realize`).
5. Sur l'OR terminé, **« Générer la facture »** : crée une `JblInvoice` (brouillon, totaux HT/TVA/TTC
   calculés par le service).

Une **vue kanban** (`Pipeline des réparations`) est disponible sur la liste des OR
(colonnes = statuts, drag & drop pour changer de statut).

## Arborescence

```text
axelor-jbl/
├── settings.gradle / build.gradle / gradle.properties   # build AOP (plugin com.axelor.app 8.2.6)
├── src/main/resources/
│   ├── axelor-config.properties                          # config appli + PostgreSQL
│   ├── META-INF/persistence.xml
│   ├── data-init/                                        # input-config.xml + input/jbl_sequence.csv
│   │                                                     # (Sequence "jbl.repair.order.seq" => OR-2026-00001)
│   ├── domains/Jbl.xml                                   # 8 entités custom (génération code AOP)
│   ├── views/                                            # Selects, grilles, formulaires, Menus, Actions
│   │                                                     # (depuis AOP 8.x, actions et vues vivent dans
│   │                                                     #  views/*.xml à racine <object-views>)
│   └── i18n/messages_fr.csv / messages_en.csv / messages.csv
└── src/main/java/com/axelor/apps/jbl/
    ├── db/repo/JblRepairOrderManagementRepository.java   # numérotation via JpaSequence
    ├── module/JblModule.java                             # bindings Guice
    ├── service/RepairOrderService(Impl).java            # workflow OR : conso JblStockMove,
    │                                                     # création JblQuotation / JblInvoice
    └── web/JblRepairOrderController.java                 # contrôleur (ActionRequest/ActionResponse)
```

## Prérequis et lancement

- JDK **21**, Gradle (wrapper recommandé), PostgreSQL.
- Créer la base : `CREATE DATABASE axelor_jbl;` puis adapter `db.default.*` dans
  `src/main/resources/axelor-config.properties`.
- Depuis la racine du projet :

```sh
./dev.sh                # DB (Docker) + app en mode dev avec hot reload
./dev.sh --no-db        # si PostgreSQL tourne déjà ailleurs
./dev.sh --no-watch     # sans la surveillance des sources Java
./gradlew run           # équivalent manuel (build + démarre sur http://localhost:8080)
```

`dev.sh` détecte automatiquement le JDK 21 et Gradle (wrapper `./gradlew` généré
au besoin), démarre le service `db` du `docker-compose.yml`, puis lance
`./gradlew run`. En mode `dev`, AOP recharge à chaud les vues XML, domaines et
i18n ; le script surveille en plus `src/main/java` et relance l'app quand le
code Java change (installer `fswatch` — `brew install fswatch` — pour une
détection instantanée, sinon repli sur un polling de 2 s).

Login par défaut AOP en mode dev : `admin` / `admin`.

### Tests

- **Tests unitaires** (JUnit 5, méthode pure sans conteneur) :
  `./gradlew test` — couvre `RepairOrderServiceImpl.compute` et
  `JblStockServiceImpl.computeNewQuantity` (entrée/sortie, stock insuffisant).
- **Tests E2E** (API REST, basic auth) : `scripts/e2e-test.sh` — démarre le scénario
  complet contre une app qui tourne : client → produit → entrée de stock (réaliser) →
  matériel → OR → compute → devis → start → complete (conso stock) → facture, avec
  vérification des séquences (`OR-`, `MAT-`, `DEV-`, `FAC-`), des totaux HT/TTC et des
  niveaux de stock. Lancer :

  ```sh
  ./dev.sh                                    # app sur http://localhost:8080/axelor-jbl
  BASE_URL=http://localhost:8080/axelor-jbl ./scripts/e2e-test.sh
  ```

  L'app servie par `./gradlew run` a le context path `/axelor-jbl`. Le basic auth REST est
  activé en dev via `auth.local.basic-auth = direct` dans `axelor-config.properties`
  (à retirer en prod).

### Nettoyage de la base de dev (données/menus hors Atelier JBL)

Par défaut AOP importe des données de démo (utilisateur `demo`) et affiche les menus
de tous les modules embarqués (Studio, Messagerie, Teamwork, Calendrier, Documents...).
Les modules `axelor-studio` / `axelor-message` restent dans le classpath (axelor-base 9.x
référence leurs classes au démarrage), mais on masque leurs menus.

Pour repartir d'une base vierge et ne garder que l'essentiel (admin + Administration + JBL) :

```sh
./scripts/reset-dev-db.sh        # recrée la base vide (docker compose down -v)
./dev.sh                         # démarre l'app : schéma + modules recréés
# puis applique le nettoyage (menus cachés, user demo supprimé) :
docker cp scripts/clean-demo-data.sql axelor-jbl-db-1:/tmp/clean.sql
docker exec axelor-jbl-db-1 psql -U axelor -d axelor_jbl -f /tmp/clean.sql
```

Menus top-level visibles après nettoyage : **Administration** (axelor-base/core) et
**Atelier JBL**. Seul l'utilisateur `admin` est conservé.

## Pistes pour la suite

- Configurer l'app **AppBase** via *Administration → Apps* (l'app **Atelier JBL** y apparaît aussi,
  code `jbl`) : multi-société, devises, unités.
- Impressions PDF de l'OR / devis / facture via le moteur BIRT AOP + modèles `.rptdesign`.
- Pièces jointes (photos avant/après) sur `JblEquipment` via `MetaFile` (champ `notes` + attachements).
- Gestion avancée du stock (seuils, inventaire) : réintégrer `axelor-stock` si besoin.
- Compta (ventilation, lettrage, paiements) : réintégrer `axelor-account` si besoin.
- Commandes fournisseurs de pièces : réintégrer `axelor-purchase` si besoin.
- SAV sur site : `axelor-helpdesk` (`Ticket` avec SLA) en addon.

## Note

- `context.app = com.axelor.studio.app.service.ScriptAppService` dans `axelor-config.properties`
  est **obligatoire** dès qu'axelor-base est embarqué : les menus d'axelor-base évaluent
  `__config__.app.isApp('base')` etc. Sans cette propriété, `__config__.app` est
  null et chaque chargement de menu logue des NPE (`Unable to evaluate menu ...`).

- Versions épinglées : plugin `com.axelor.app` **8.2.6** (settings.gradle) et `axelor-base` **9.2.1**
  (gradle.properties `axelorBaseVersion`). Ne PAS remettre de wildcard `8.2.+` sur axelor-base :
  les versions 8.2.x publiées d'axelor-base référencent `com.axelor.auth.AuditInterceptor`, absent du
  core 8.2.6 (classe supprimée en 8.2), et tirent des addons javax incompatibles Jakarta.
- `build.gradle` exclut `org.codehaus.groovy` d'axelor-base (conflit de capacité avec le
  `org.apache.groovy:4.x` d'AOP 8.2) et embarque le driver PostgreSQL (`runtimeOnly`).
- En AOP 8.2 : domaines en `<module/>` + `<entity>` frères, vues/actions en racine `<object-views>`,
  `<text>` remplacé par `<string large="true"/>`, `scale` exige `precision` sur les décimaux,
  exceptions dans `com.axelor.apps.base` (`AxelorMessageException` + `TraceBackRepository.CATEGORY_*`),
  repositories générés dans `<package>.db.repo`, `ActionView` dans `com.axelor.meta.schema.actions`.
- La persistence-unit doit s'appeler **`persistenceUnit`** et le driver JDBC doit être déclaré
  (`db.default.driver`), sinon « No suitable driver » au démarrage.

## Docker

Image multi-stage : build du WAR avec Gradle (JDK 21) puis déploiement sur
**Tomcat 10.1** (Jakarta EE 10, requis par AOP 8.x) avec le WAR en `ROOT.war`
(application servie sur `http://localhost:8080/`).

```sh
docker build -t axelor-jbl:latest .          # build de l'image seule
docker compose up -d --build                  # app + PostgreSQL, app sur :8080
```

La configuration de la base est passée par variables d'environnement au format
AOP `AXELOR_CONFIG_<CLÉ>` (ex. `db.default.url` → `AXELOR_CONFIG_DB_DEFAULT_URL`) ;
voir `docker-compose.yml`. En prod, pense à changer le mot de passe `admin` initial.

## CI (GitHub Actions)

`.github/workflows/ci.yml` :

- **build** (push + PR) : JDK 21 + Gradle 8.14.3, `gradle clean build` (compile, tests, WAR) ;
- **docker** (push uniquement) : build de l'image et push sur **GHCR**
  (`ghcr.io/<owner>/axelor-jbl`), tags `v*` (semver), `sha` court, `latest` sur `main`,
  cache BuildKit `gha` ;
- **smoke** (push sur `main`) : `docker compose up`, attend que l'app réponde sur `:8080`,
  vérifie la page servie, puis teardown.

Pour activer le push GHCR : rien à configurer côté dépôt, le `GITHUB_TOKEN` avec
`permissions: packages: write` suffit (déjà dans le workflow). Rendre le package public
se fait dans les paramètres du repo/package sur GitHub.
