;; langage:genere module.wat
;; Listing de module.wasm, tiré des mêmes instructions que le binaire, pour la relecture.
;; En tête du binaire, juste après l'en-tête, la section personnalisée `langage:genere` (le marqueur) : elle n'a pas d'équivalent dans ce listing.
;; Un import, hote.refuser, pour refuser une entrée en donnant un motif ; aucune mémoire, aucune table, aucune globale.
;; Refus 1 : un `Int` hors des bornes de son paramètre.
;; Un arrêt sans motif (unreachable seul) n'est pas une entrée refusée : un dépassement, un résultat hors de ses bornes, soit un bogue.
(module
  (type $t0 (func (param i32)))
  (type $t1 (func (param i64) (result i64)))
  ;; fonction 0, importée : l'hôte arrête l'appel en donnant le motif ; si jamais il rend la main, le module s'arrête quand même (unreachable)
  (import "hote" "refuser" (func $refuser (type $t0)))
  ;; fonction 1 : route GET /suivant (n: Int<0..1000>) -> Int  (source, ligne 3)
  (func (type $t1) (param $n i64) (result i64) (local $r.1 i64)
    ;; le sas : n doit être entre 0 et 1000, sinon refus 1
    local.get $n
    i64.const 0
    i64.lt_s
    local.get $n
    i64.const 1000
    i64.gt_s
    i32.or
    if
      i32.const 1
      call $refuser
      unreachable
    end
    ;; n + 1 (ligne 4) : arrêt sans motif si le signe du résultat diffère de celui des deux opérandes
    local.get $n
    i64.const 1
    i64.add
    local.set $r.1
    local.get $n
    local.get $r.1
    i64.xor
    i64.const 1
    local.get $r.1
    i64.xor
    i64.and
    i64.const 0
    i64.lt_s
    if
      unreachable
    end
    local.get $r.1
  )
  ;; les exports, dans l'ordre du binaire : les routes
  (export "GET /suivant" (func 1))
)
