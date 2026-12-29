// Un faux pinceau : le contexte 2D d'une toile, qui note les ordres reçus au lieu de peindre.
//
// L'image : la partition plutôt que le concert. On ne sait pas comment ça sonne, mais deux partitions identiques donnent le
// même morceau : pour vérifier que « même graine, même dessin », il suffit de comparer les ordres.
//
// Il est plus strict que le vrai : un nom inconnu n'existe pas, et un nombre qui n'en est pas un (NaN, Infinity) lève une
// erreur là où le vrai pinceau saute l'ordre sans rien dire.

import { empreinte } from '../graphique/hasard.js';

const ORDRES = new Set(('save restore reset scale rotate translate transform setTransform resetTransform clearRect fillRect strokeRect '
  + 'beginPath closePath moveTo lineTo quadraticCurveTo bezierCurveTo arcTo rect roundRect arc ellipse fill stroke clip fillText '
  + 'strokeText drawImage putImageData setLineDash').split(' '));
const REGLAGES = new Set(('globalAlpha globalCompositeOperation imageSmoothingEnabled imageSmoothingQuality strokeStyle fillStyle '
  + 'shadowOffsetX shadowOffsetY shadowBlur shadowColor filter lineWidth lineCap lineJoin miterLimit lineDashOffset font textAlign '
  + 'textBaseline direction letterSpacing wordSpacing fontKerning').split(' '));

/**
 * Rend { pinceau, ordres, empreinte() }. Les nombres sont notés à `decimales` près : sinus et cosinus peuvent différer au
 * dernier chiffre d'un navigateur à l'autre, sans que l'œil y voie rien.
 * @param {{ canvas?: any, decimales?: number }} [options]
 */
export function creerPinceau({ canvas = null, decimales = 3 } = {}) {
  const ordres = [];
  const pile = [];
  let etat = { font: '10px sans-serif' };

  const noter = (chose) => {
    if (typeof chose === 'number') {
      if (!Number.isFinite(chose)) {
        throw new RangeError(`Le vrai pinceau ignorerait cet ordre en silence : ${chose}.`);
      }
      return Number(chose.toFixed(decimales)) + 0;
    }
    if (Array.isArray(chose)) {
      return chose.map(noter);
    }
    if (typeof chose !== 'object' || chose === null) {
      return chose;
    }
    // Un dégradé compte pour ce qu'il montre, une toile collée pour ce qu'on y a dessiné : jamais pour le jour où on les a faits.
    return chose.description?.map(noter) ?? (chose.releve ? ['toile', chose.releve.empreinte()] : chose.constructor.name);
  };
  const ordonner = (nom, ...details) => ordres.push([nom, ...details.map(noter)]);

  const creerUnDegrade = (sorte) => (...details) => {
    const description = [sorte, ...details];
    return { description, addColorStop: (place, couleur) => description.push(place, couleur) };
  };
  const creerDesPoints = (width, height) => ({ width, height, data: new Uint8ClampedArray(width * height * 4) });
  const outils = {
    canvas,
    createLinearGradient: creerUnDegrade('createLinearGradient'),
    createRadialGradient: creerUnDegrade('createRadialGradient'),
    createConicGradient: creerUnDegrade('createConicGradient'),
    createImageData: creerDesPoints,
    getImageData: (_x, _y, largeur, hauteur) => creerDesPoints(largeur, hauteur),
    /** Une police imaginaire : chaque lettre fait la moitié de sa taille. */
    measureText: (texte) => ({ width: [...String(texte)].length * (parseFloat(/([\d.]+)px/.exec(etat.font)?.[1] ?? '10') / 2) }),
    getLineDash: () => [...(etat.tirets ?? [])],
    save: () => {
      ordonner('save');
      pile.push({ ...etat });
    },
    restore: () => {
      ordonner('restore');
      etat = pile.pop() ?? etat;
    },
    setLineDash: (tirets) => {
      ordonner('setLineDash', tirets);
      etat.tirets = tirets;
    },
    putImageData: (points, ...details) => ordonner('putImageData', empreinte(points.data.join()), ...details),
  };

  const pinceau = new Proxy({}, {
    get(_, nom) {
      if (Object.hasOwn(outils, nom)) {
        return outils[nom];
      }
      if (ORDRES.has(nom)) {
        return (...details) => {
          ordonner(nom, ...details);
        };
      }
      if (REGLAGES.has(nom)) {
        return etat[nom];
      }
      throw new TypeError(`Le pinceau n’a pas « ${String(nom)} ».`);
    },
    set(_, nom, valeur) {
      if (!REGLAGES.has(nom)) {
        throw new TypeError(`Le pinceau n’a pas de réglage « ${String(nom)} ».`);
      }
      ordonner(`${nom} =`, valeur);
      etat[nom] = valeur;
      return true;
    },
  });
  return {
    pinceau,
    ordres,
    /** Combien de save() attendent leur restore(). */
    enSuspens: () => pile.length,
    empreinte: () => empreinte(JSON.stringify(ordres)),
  };
}
