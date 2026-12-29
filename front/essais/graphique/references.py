# Les valeurs de reference des modules de graphique/, calculees a part : un autre langage, 50 chiffres, et d'autres
# methodes que le code qu'elles jugent. Bibliotheque standard seulement.
#
#   py -3.12 essais/graphique/references.py      reecrit essais/graphique/references.js
#
#   Bezier        polynomes de Bernstein en fractions exactes          (le code : De Casteljau)
#   acceleration  dichotomie a 1e-40                                   (second juge, a l'ecran : le navigateur)
#   ressort       serie de Taylor de l'equation du mouvement           (le code : solution exacte)
#   couleurs      formules de CSS Color 4 et d'Oklab en Decimal        (le code : nombres a virgule du navigateur)
#   empreintes    vecteurs publies par la RFC 9923, et calcul en entiers
#
# Les tolerances ont ete ecrites ici AVANT le code. Fichier en ASCII pur.

import json
import os
import struct
from decimal import Decimal as D, getcontext, localcontext
from fractions import Fraction

getcontext().prec = 50

TOLERANCES = {
    'exact': 0,            # empreintes, tirages : le bit pres
    'calcul': 1e-12,       # matrices, Bezier, bruit, couleurs : quelques arrondis de virgule flottante
    'ressort': 1e-9,       # position et vitesse, quel que soit le temps ecoule
    'acceleration': 1e-6,  # bien en dessous d'un pixel sur un ecran de 10 000 points
    'couleur_ecran': 1,    # sur 255 : l'arrondi d'un canal quand on compare au navigateur
}

M32 = 0xFFFFFFFF


# ---------------------------------------------------------------- hasard

def fnv1a(texte):
    octets = texte.encode('utf-16-le')
    h = 0x811C9DC5
    for i in range(0, len(octets), 2):
        h ^= octets[i] | (octets[i + 1] << 8)
        h = (h * 0x01000193) & M32
    return h


def mulberry32(graine):
    etat = graine & M32
    while True:
        etat = (etat + 0x6D2B79F5) & M32
        t = ((etat ^ (etat >> 15)) * (etat | 1)) & M32
        t ^= (t + (((t ^ (t >> 7)) * (t | 61)) & M32)) & M32
        yield t ^ (t >> 14)


def fmix32(h):
    h ^= h >> 16
    h = (h * 0x85EBCA6B) & M32
    h ^= h >> 13
    h = (h * 0xC2B2AE35) & M32
    return h ^ (h >> 16)


def premiers(graine, n):
    suite = mulberry32(graine)
    return [next(suite) for _ in range(n)]


# ---------------------------------------------------------------- bruit

def f32(x):
    return struct.unpack('f', struct.pack('f', x))[0]


def bruit_de_valeur(graine, cote, x, y):
    suite = mulberry32(graine)
    grille = [f32(next(suite) / 4294967296) for _ in range(cote * cote)]
    i, j = x.__floor__(), y.__floor__()
    lisse = lambda t: t * t * (3 - 2 * t)
    u, v = lisse(x - i), lisse(y - j)
    g = lambda a, b: grille[(b % cote) * cote + a % cote]
    return (g(i, j) * (1 - u) + g(i + 1, j) * u) * (1 - v) + (g(i, j + 1) * (1 - u) + g(i + 1, j + 1) * u) * v


def bruit_de_perlin(graine, x, y):
    # Table de 256 rangs melangee par Fisher-Yates ; huit pentes de longueur 1 ; adoucissement 6t^5 - 15t^4 + 10t^3.
    suite = mulberry32(graine)
    rangs = list(range(256))
    for i in range(255, 0, -1):
        j = (next(suite) * (i + 1)) >> 32
        rangs[i], rangs[j] = rangs[j], rangs[i]
    d = 0.5 ** 0.5
    pentes = [(1, 0), (d, d), (0, 1), (-d, d), (-1, 0), (-d, -d), (0, -1), (d, -d)]
    i, j = x.__floor__(), y.__floor__()
    fx, fy = x - i, y - j

    def coin(a, b):
        px, py = pentes[rangs[(rangs[(i + a) & 255] + j + b) & 255] & 7]
        return px * (fx - a) + py * (fy - b)

    doux = lambda t: t * t * t * (t * (t * 6 - 15) + 10)
    u, v = doux(fx), doux(fy)
    haut = coin(0, 0) + u * (coin(1, 0) - coin(0, 0))
    bas = coin(0, 1) + u * (coin(1, 1) - coin(0, 1))
    return (haut + v * (bas - haut)) * 2 ** 0.5


# ---------------------------------------------------------------- courbes

def binome(n, k):
    r = 1
    for i in range(k):
        r = r * (n - i) // (i + 1)
    return r


def bernstein(points, t):
    n = len(points) - 1
    return [float(sum(Fraction(p[axe]) * binome(n, k) * t ** k * (1 - t) ** (n - k) for k, p in enumerate(points))) for axe in (0, 1)]


def acceleration(x1, y1, x2, y2, x):
    x1, y1, x2, y2, x = (D(str(v)) for v in (x1, y1, x2, y2, x))
    ordonnee = lambda a, b, t: 3 * a * t * (1 - t) ** 2 + 3 * b * t * t * (1 - t) + t ** 3
    bas, haut = D(0), D(1)
    while haut - bas > D('1e-40'):
        milieu = (bas + haut) / 2
        if ordonnee(x1, x2, milieu) < x:
            bas = milieu
        else:
            haut = milieu
    return float(ordonnee(y1, y2, bas))


# ---------------------------------------------------------------- ressort : m x'' = -k x - c x', par sa serie de Taylor

def ressort(k, c, m, ecart, vitesse, t):
    # Pour un ressort tres freine, les termes montent jusqu'a 10^350 avant de s'annuler entre eux : avec 50 chiffres, le
    # resultat n'en gardait aucun de juste (vu au premier essai). 500 chiffres suffisent.
    with localcontext() as contexte:
        contexte.prec = 500
        k, c, m, t = (D(str(v)) for v in (k, c, m, t))
        a, b = D(str(ecart)), D(str(vitesse))
        x, v, facteur, n = D(0), D(0), D(1), 0
        # facteur = t^n / n! ; a et b = les derivees n-ieme et (n+1)-ieme au depart.
        while n < 100 or abs(a * facteur) > D('1e-45') or abs(b * facteur) > D('1e-45'):
            x += a * facteur
            v += b * facteur
            a, b = b, -(k * a + c * b) / m
            n += 1
            facteur = facteur * t / n
        return [float(x), float(v)]


# ---------------------------------------------------------------- couleurs

def lineaire(canal):
    c = D(canal) / 255
    return c / D('12.92') if c <= D('0.04045') else ((c + D('0.055')) / D('1.055')) ** D('2.4')


def canaux(hexa):
    return [int(hexa[i:i + 2], 16) for i in (1, 3, 5)]


def oklab(hexa):
    r, g, b = (lineaire(c) for c in canaux(hexa))
    m1 = [['0.4122214708', '0.5363325363', '0.0514459929'], ['0.2119034982', '0.6806995451', '0.1073969566'],
          ['0.0883024619', '0.2817188376', '0.6299787005']]
    m2 = [['0.2104542553', '0.7936177850', '-0.0040720468'], ['1.9779984951', '-2.4285922050', '0.4505937099'],
          ['0.0259040371', '0.7827717662', '-0.8086757660']]
    lms = [sum(D(x) * y for x, y in zip(ligne, (r, g, b))) for ligne in m1]
    racines = [v ** (D(1) / 3) if v > 0 else D(0) for v in lms]
    return [float(sum(D(x) * y for x, y in zip(ligne, racines))) for ligne in m2]


def luminance(hexa):
    r, g, b = (lineaire(c) for c in canaux(hexa))
    return D('0.2126') * r + D('0.7152') * g + D('0.0722') * b


def contraste(un, autre):
    a, b = sorted((luminance(un), luminance(autre)))
    return float((b + D('0.05')) / (a + D('0.05')))


# ---------------------------------------------------------------- tout ecrire

CUBIQUE = [(10, 80), (25, 5), (90, 0), (120, 70)]
QUADRATIQUE = [(0, 0), (50, 100), (100, 0)]
RESSORTS = [
    ('rebondit', 100, 10, 1), ('presque critique', 170, 26, 1), ('critique', 100, 20, 1),
    ('a un cheveu du critique', 100, 20.0000001, 1), ('lent', 100, 60, 2), ('tres amorti', 40, 400, 1),
]
COURBES = [('ease', 0.25, 0.1, 0.25, 1), ('ease-in-out', 0.42, 0, 0.58, 1), ('les trois sites', 0.2, 0.7, 0.2, 1),
           ('depasse', 0.34, 1.56, 0.64, 1), ('raide', 1, 0, 0, 1), ('plate au depart', 0, 0, 1, 1)]
TEINTES = ['#ffffff', '#000000', '#767676', '#777777', '#ff0000', '#00ff00', '#0000ff', '#3b2f8f', '#b57b1e', '#0a0a12', '#010203']
POINTS = [(0.0, 0.0), (0.5, 0.5), (3.25, 7.75), (-2.3, 11.9), (100.125, -45.625), (63.99, 64.01)]

references = {
    'tolerances': TOLERANCES,
    'empreintes': [[t, fnv1a(t)] for t in ['', 'a', 'foobar', '2026-12-22/monde', 'Le Voyage dans la Lune\0teinte', '\u00e9t\u00e9 \U0001f30d']],
    'disperses': [[h, fmix32(h)] for h in [0, 1, 0x811C9DC5, 0xFFFFFFFF]],
    'tirages': [[g, premiers(g, 6)] for g in [0, 1, 20261222, 0xFFFFFFFF]],
    'bruitDeValeur': [[g, x, y, bruit_de_valeur(g, 64, x, y)] for g in (1, 20261222) for x, y in POINTS],
    'bruitDePerlin': [[g, x, y, bruit_de_perlin(g, x, y)] for g in (1, 20261222) for x, y in POINTS],
    'bezier': [[p, i / 10, bernstein(p, Fraction(i, 10))] for p in (QUADRATIQUE, CUBIQUE) for i in range(11)],
    'accelerations': [[nom, [x1, y1, x2, y2], [[i / 20, acceleration(x1, y1, x2, y2, i / 20)] for i in range(1, 20)]]
                      for nom, x1, y1, x2, y2 in COURBES],
    'ressorts': [[nom, [k, c, m], [[e, v, t, ressort(k, c, m, e, v, t)] for e, v in ((-1, 0), (0.5, -8)) for t in (0.016, 0.1, 0.4, 2)]]
                 for nom, k, c, m in RESSORTS],
    'oklab': [[h, oklab(h)] for h in TEINTES],
    'contrastes': [[a, b, contraste(a, b)] for a, b in [('#ffffff', '#000000'), ('#767676', '#ffffff'), ('#777777', '#ffffff'),
                                                        ('#3b2f8f', '#b57b1e'), ('#0a0a12', '#010203'), ('#ff0000', '#ff0000')]],
}

# Les vecteurs publies de la RFC 9923 : si ce script se trompait, il ne pourrait pas ecrire son fichier.
assert [fnv1a(t) for t in ('', 'a', 'foobar')] == [0x811C9DC5, 0xE40C292C, 0xBF9CF968]

ici = os.path.dirname(os.path.abspath(__file__))
lignes = ['// Ecrit par references.py : ne pas modifier a la main.', 'export const REFERENCES = Object.freeze({']
for cle, valeur in references.items():
    if isinstance(valeur, dict):
        lignes.append(f'  {cle}: {json.dumps(valeur)},')
    else:
        lignes.append(f'  {cle}: [')
        lignes.extend(f'    {json.dumps(v)},' for v in valeur)
        lignes.append('  ],')
lignes.append('});')
with open(os.path.join(ici, 'references.js'), 'w', encoding='utf-8', newline='\n') as sortie:
    sortie.write('\n'.join(lignes) + '\n')
print(len(lignes), 'lignes')
