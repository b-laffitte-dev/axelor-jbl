#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# Tests E2E de l'application JBL Atelier via l'API REST AOP (basic auth).
#
# Prérequis : l'app tourne (ex: ./dev.sh) et la base est initialisée.
#   BASE_URL=http://localhost:8080/axelor-jbl AUTH=admin:admin ./scripts/e2e-test.sh
#
# Scénario : client -> produit -> entrée de stock -> matériel -> OR avec ligne
#   pièce -> compute -> devis -> démarrage -> terminaison (conso stock) -> facture.
# ---------------------------------------------------------------------------
set -euo pipefail
cd "$(dirname "$0")/.."

BASE="${BASE_URL:-http://localhost:8080/axelor-jbl}"
AUTH="${AUTH:-admin:admin}"
PASS=0
FAIL=0

log()  { echo "[e2e] $*"; }
ok()   { PASS=$((PASS + 1)); echo "  PASS  $*"; }
ko()   { FAIL=$((FAIL + 1)); echo "  FAIL  $*"; }
check() { # <desc> <attendu> <obtenu>
  if [ "$2" = "$3" ]; then ok "$1 = $3"; else ko "$1 : attendu '$2', obtenu '$3'"; fi
}
check_prefix() { # <desc> <prefix> <obtenu>
  case "$3" in "$2"*) ok "$1 commence par '$2' ($3)" ;; *) ko "$1 : attendu prefixe '$2', obtenu '$3'" ;; esac
}

api() { # <METHOD> <path> [body]
  local m="$1" p="$2" b="${3:-}"
  if [ -n "$b" ]; then
    curl -s --max-time 30 -u "$AUTH" -H "Content-Type: application/json" -X "$m" "$BASE$p" -d "$b"
  else
    curl -s --max-time 30 -u "$AUTH" -X "$m" "$BASE$p"
  fi
}
post() { api POST "$@"; }
get()  { api GET "$@"; }

create() { # <model> <json-data> -> id (stdout)
  local model="$1" body="$2" r status id
  r=$(post "/ws/rest/$model" "{\"data\": $body}")
  status=$(jq -r '.status // "null"' <<<"$r")
  id=$(jq -r '.data[0].id // "null"' <<<"$r")
  if [ "$status" = "0" ] && [ "$id" != "null" ]; then echo "$id"; else
    echo "création $model a échoué: $(head -c 400 <<<"$r")" >&2; return 1
  fi
}

field() { # <model> <id> <champ> -> valeur brute
  jq -r ".data[0].$3 // \"null\"" <<<"$(get "/ws/rest/$1/$2")"
}
fieldnum() { # <model> <id> <champ> -> valeur numérique normalisée (10.00 -> 10)
  jq -r ".data[0].$3 | if . == null then \"null\" else (((tostring | tonumber) + 0) | tostring) end" \
    <<<"$(get "/ws/rest/$1/$2")"
}
stock_of() { # <product-id> -> quantité normalisée
  jq -r --argjson p "$1" '.data[]? | select(.product.id == $p) | .quantity | if . == null then "null" else (((tostring | tonumber) + 0) | tostring) end' \
    <<<"$(get "/ws/rest/com.axelor.apps.jbl.db.JblStockLevel?limit=100")"
}

call_action() { # <action> <model> <id> -> status
  local r
  r=$(post "/ws/action" "{\"action\": \"$1\", \"data\": {\"context\": {\"id\": $3, \"_model\": \"$2\"}}}")
  jq -r '.status // "null"' <<<"$r"
}

# --- 0. Attente du boot -----------------------------------------------------
log "attente de l'app sur $BASE ..."
BOOT_OK=0
for i in $(seq 1 120); do
  code=$(curl -s --max-time 30 -o /dev/null -w "%{http_code}" -u "$AUTH" "$BASE/ws/rest/com.axelor.apps.base.db.Partner?limit=1" || true)
  if [ "$code" = "200" ]; then BOOT_OK=1; break; fi
  sleep 5
done
if [ "$BOOT_OK" != "1" ]; then log "l'app ne répond pas sur $BASE (dernier code: $code)"; exit 1; fi
ok "app en ligne (API REST répond 200 avec basic auth)"

# --- 1. Données de base ------------------------------------------------------
log "création du client, du produit, du stock, du matériel..."
# partnerSeq explicite : l'app base n'est pas configurée (pas de séquence par défaut)
PARTNER=$(create "com.axelor.apps.base.db.Partner" '{"name": "Client E2E", "isCustomer": true, "partnerSeq": "CLI-E2E-001"}')
ok "Partner créé (id=$PARTNER)"

PRODUCT=$(create "com.axelor.apps.base.db.Product" '{"name": "Vis 5x20 E2E", "productTypeSelect": "storable"}')
ok "Product storable créé (id=$PRODUCT)"

MOVE_IN=$(create "com.axelor.apps.jbl.db.JblStockMove" "{\"moveTypeSelect\": 0, \"moveDate\": \"2026-01-15\", \"fromLocation\": \"Fournisseur\", \"toLocation\": \"Magasin atelier\", \"lineList\": [{\"product\": {\"id\": $PRODUCT}, \"description\": \"Réception vis\", \"quantity\": 10}]}")
ST=$(call_action "action-jbl-stock-move-method-realize" "com.axelor.apps.jbl.db.JblStockMove" "$MOVE_IN")
check "réalisation du mouvement d'entrée (status)" "0" "$ST"

STOCK=$(stock_of "$PRODUCT")
check "niveau de stock après entrée de 10" "10" "$STOCK"

EQUIP=$(create "com.axelor.apps.jbl.db.JblEquipment" "{\"name\": \"Tondeuse E2E\", \"brand\": \"TestBrand\", \"model\": \"T-100\", \"partner\": {\"id\": $PARTNER}}")
ok "JblEquipment créé (id=$EQUIP)"
check_prefix "code matériel (séquence MAT-)" "MAT-" "$(field "com.axelor.apps.jbl.db.JblEquipment" "$EQUIP" "code")"

# --- 2. Ordre de réparation -------------------------------------------------
log "création de l'OR avec une ligne pièce (qty 2 x 5 EUR)..."
OR=$(create "com.axelor.apps.jbl.db.JblRepairOrder" "{\"partner\": {\"id\": $PARTNER}, \"equipment\": {\"id\": $EQUIP}, \"receptionDate\": \"2026-01-15\", \"repairLineList\": [{\"lineTypeSelect\": 0, \"product\": {\"id\": $PRODUCT}, \"description\": \"Vis 5x20\", \"quantity\": 2, \"unitPriceHT\": 5}]}")
ok "JblRepairOrder créé (id=$OR)"
check_prefix "numéro d'OR (séquence OR-)" "OR-" "$(field "com.axelor.apps.jbl.db.JblRepairOrder" "$OR" "name")"
check "statut initial (brouillon)" "0" "$(fieldnum "com.axelor.apps.jbl.db.JblRepairOrder" "$OR" "statusSelect")"

ST=$(call_action "action-jbl-repair-order-method-compute" "com.axelor.apps.jbl.db.JblRepairOrder" "$OR")
check "action compute (status)" "0" "$ST"
check "totalHT de l'OR = 2 x 5" "10" "$(fieldnum "com.axelor.apps.jbl.db.JblRepairOrder" "$OR" "totalHT")"

# --- 3. Devis ----------------------------------------------------------------
log "génération du devis depuis l'OR..."
ST=$(call_action "action-jbl-repair-order-method-to-quotation" "com.axelor.apps.jbl.db.JblRepairOrder" "$OR")
check "action to-quotation (status)" "0" "$ST"
QUOT=$(field "com.axelor.apps.jbl.db.JblRepairOrder" "$OR" "quotation.id")
check "OR lié à un devis (quotation.id non null)" "true" "$([ "$QUOT" != "null" ] && echo true || echo false)"
if [ "$QUOT" != "null" ]; then
  check_prefix "numéro de devis (séquence DEV-)" "DEV-" "$(field "com.axelor.apps.jbl.db.JblQuotation" "$QUOT" "name")"
  check "devis totalHT" "10" "$(fieldnum "com.axelor.apps.jbl.db.JblQuotation" "$QUOT" "totalHT")"
  check "devis totalTTC (TVA 20%)" "12" "$(fieldnum "com.axelor.apps.jbl.db.JblQuotation" "$QUOT" "totalTTC")"
fi

# --- 4. Démarrage + terminaison (consommation stock) --------------------------
log "démarrage de la réparation..."
ST=$(call_action "action-jbl-repair-order-method-start" "com.axelor.apps.jbl.db.JblRepairOrder" "$OR")
check "action start (status)" "0" "$ST"
check "statut après start = en cours (1)" "1" "$(fieldnum "com.axelor.apps.jbl.db.JblRepairOrder" "$OR" "statusSelect")"

log "terminaison de la réparation (consommation des 2 vis)..."
ST=$(call_action "action-jbl-repair-order-method-complete" "com.axelor.apps.jbl.db.JblRepairOrder" "$OR")
check "action complete (status)" "0" "$ST"
check "statut après complete = terminée (2)" "2" "$(fieldnum "com.axelor.apps.jbl.db.JblRepairOrder" "$OR" "statusSelect")"
MOVE_OUT=$(field "com.axelor.apps.jbl.db.JblRepairOrder" "$OR" "stockMove.id")
check "OR lié à un mouvement de stock" "true" "$([ "$MOVE_OUT" != "null" ] && echo true || echo false)"
STOCK=$(stock_of "$PRODUCT")
check "stock restant après conso de 2 vis" "8" "$STOCK"

# --- 5. Facture --------------------------------------------------------------
log "génération de la facture depuis l'OR terminé..."
ST=$(call_action "action-jbl-repair-order-method-to-invoice" "com.axelor.apps.jbl.db.JblRepairOrder" "$OR")
check "action to-invoice (status)" "0" "$ST"
INV=$(field "com.axelor.apps.jbl.db.JblRepairOrder" "$OR" "invoice.id")
check "OR lié à une facture (invoice.id non null)" "true" "$([ "$INV" != "null" ] && echo true || echo false)"
if [ "$INV" != "null" ]; then
  check_prefix "numéro de facture (séquence FAC-)" "FAC-" "$(field "com.axelor.apps.jbl.db.JblInvoice" "$INV" "name")"
  check "facture totalHT" "10" "$(fieldnum "com.axelor.apps.jbl.db.JblInvoice" "$INV" "totalHT")"
  check "facture totalTTC (TVA 20%)" "12" "$(fieldnum "com.axelor.apps.jbl.db.JblInvoice" "$INV" "totalTTC")"
fi

# --- Bilan -------------------------------------------------------------------
echo
echo "==============================================="
echo "  E2E : $PASS réussi(s), $FAIL échoué(s)"
echo "==============================================="
[ "$FAIL" -eq 0 ]
