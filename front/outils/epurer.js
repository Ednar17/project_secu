// Épurer un fichier pour la livraison : retirer les commentaires, l'indentation et les lignes vides, rien d'autre. Aucun
// nom n'est raccourci, l'ordre ne change pas : ce qui est livré se lit encore.
//
// Pour le JavaScript, il faut savoir où l'on est (dans un texte, une expression régulière, un gabarit entre accents
// graves, ou du code), parce que « // » n'est un commentaire que dans du code. On avance donc caractère par caractère.
// Un essai compare l'arbre syntaxique de tous nos fichiers avant et après.

const AVANT_UNE_EXPRESSION = new Set(['return', 'typeof', 'instanceof', 'in', 'of', 'new', 'delete', 'void', 'throw',
  'case', 'do', 'else', 'yield', 'await']);
const AVANT_UNE_CONDITION = new Set(['if', 'while', 'for', 'with']);

/** Le rang qui suit la fin d'un texte entre guillemets commencé en `i`. */
function finDuTexte(source, i) {
  const guillemet = source[i];
  let j = i + 1;
  while (source[j] !== guillemet) {
    if (j >= source.length || source[j] === '\n') {
      throw new SyntaxError(`Texte non fermé, au caractère ${i}.`);
    }
    j += source[j] === '\\' ? 2 : 1;
  }
  return j + 1;
}

/** Le rang qui suit une expression régulière commencée en `i`, ou -1 si ce n'en est pas une (fin de ligne d'abord). */
function finDeLExpression(source, i) {
  let dansUnCrochet = false;
  for (let j = i + 1; j < source.length && source[j] !== '\n'; j += 1) {
    if (source[j] === '\\') {
      j += 1;
    } else if (source[j] === '[') {
      dansUnCrochet = true;
    } else if (source[j] === ']') {
      dansUnCrochet = false;
    } else if (source[j] === '/' && !dansUnCrochet) {
      return j + 1 + /^[a-z]*/.exec(source.slice(j + 1, j + 12))[0].length;
    }
  }
  return -1;
}

/** Un source JavaScript sans ses commentaires ni ses lignes vides. */
export function epurerJs(source) {
  let sortie = '';
  // Le dernier morceau de code qui compte (mot, nombre, signe), pour savoir si « / » divise ou ouvre une expression.
  let dernier = '';
  // Pour chaque parenthèse ouverte : était-ce celle d'un if, d'un while… ? Après elle, « / » ouvre une expression.
  const parentheses = [];
  let apresUneCondition = false;
  // Pour chaque « ${ » ouvert dans un gabarit : combien d'accolades sont ouvertes dedans.
  const gabarits = [];
  let espace = false;
  let ligne = false;

  const poser = (morceau) => {
    if (ligne && sortie !== '') {
      sortie += '\n';
    } else if (espace && sortie !== '') {
      sortie += ' ';
    }
    ligne = false;
    espace = false;
    sortie += morceau;
  };

  /** Recopie un gabarit tel quel à partir de `i` (après l'accent grave ou après « } »), jusqu'à sa fin ou un « ${ ». */
  const recopierLeGabarit = (i) => {
    let j = i;
    while (source[j] !== '`') {
      if (j >= source.length) {
        throw new SyntaxError(`Gabarit non fermé, au caractère ${i}.`);
      }
      if (source[j] === '$' && source[j + 1] === '{') {
        sortie += source.slice(i, j + 2);
        gabarits.push(0);
        dernier = '{';
        return j + 2;
      }
      j += source[j] === '\\' ? 2 : 1;
    }
    sortie += source.slice(i, j + 1);
    dernier = '`';
    return j + 1;
  };

  let i = 0;
  while (i < source.length) {
    const c = source[i];
    if (c === '\n' || c === '\r') {
      ligne = true;
      i += 1;
    } else if (/\s/.test(c)) {
      espace = true;
      i += 1;
    } else if (c === '/' && source[i + 1] === '/') {
      const fin = source.indexOf('\n', i);
      i = fin === -1 ? source.length : fin;
    } else if (c === '/' && source[i + 1] === '*') {
      const fin = source.indexOf('*/', i + 2);
      if (fin === -1) {
        throw new SyntaxError(`Commentaire non fermé, au caractère ${i}.`);
      }
      if (source.slice(i, fin).includes('\n')) {
        ligne = true;
      }
      espace = true;
      i = fin + 2;
    } else if (c === "'" || c === '"') {
      const fin = finDuTexte(source, i);
      poser(source.slice(i, fin));
      dernier = c;
      i = fin;
    } else if (c === '`') {
      poser(c);
      i = recopierLeGabarit(i + 1);
    } else if (c === '}' && gabarits.length > 0 && gabarits[gabarits.length - 1] === 0) {
      poser(c);
      gabarits.pop();
      i = recopierLeGabarit(i + 1);
    } else if (/[\p{L}\p{N}_$#\\]/u.test(c)) {
      const mot = /^[\p{L}\p{N}\p{M}_$#\\\u200c\u200d]+/u.exec(source.slice(i, i + 200))[0];
      poser(mot);
      dernier = mot;
      i += mot.length;
    } else {
      const ouvreUneExpression = c === '/' && (dernier === '' || AVANT_UNE_EXPRESSION.has(dernier)
        || (dernier === ')' ? apresUneCondition : /^[^\p{L}\p{N}_$\])'"`]/u.test(dernier) && !/^(?:\+\+|--)$/.test(dernier)));
      const fin = ouvreUneExpression ? finDeLExpression(source, i) : -1;
      if (fin !== -1) {
        poser(source.slice(i, fin));
        dernier = ')';
        apresUneCondition = false;
        i = fin;
        continue;
      }
      if (c === '(') {
        parentheses.push(AVANT_UNE_CONDITION.has(dernier));
      } else if (c === ')') {
        apresUneCondition = parentheses.pop() ?? false;
      } else if (gabarits.length > 0 && c === '{') {
        gabarits[gabarits.length - 1] += 1;
      } else if (gabarits.length > 0 && c === '}') {
        gabarits[gabarits.length - 1] -= 1;
      }
      const signe = (c === '+' || c === '-') && source[i + 1] === c ? c + c : c;
      poser(signe);
      dernier = signe;
      i += signe.length;
    }
  }
  return `${sortie}\n`;
}

function rangerLesLignes(texte) {
  return `${texte.split('\n').map((l) => l.trim()).filter((l) => l !== '').join('\n')}\n`;
}

/** Une feuille de style sans ses commentaires ni ses lignes vides ; les chaînes restent telles quelles. */
export function epurerCss(source) {
  return rangerLesLignes(source.replace(/"(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'|\/\*[\s\S]*?\*\//g,
    (morceau) => (morceau.startsWith('/*') ? '' : morceau)));
}

/** Une page sans ses commentaires ni ses lignes vides ; refuse un script en ligne, garde les pre et les textarea. */
export function epurerHtml(source) {
  if (/<script\b(?![^>]*\ssrc=)/i.test(source)) {
    throw new Error('Un script en ligne : notre politique de sécurité le refuserait, et cet outil ne sait pas l’épurer.');
  }
  // Dans un pre ou un textarea, chaque espace se voit : ces morceaux passent entiers. Le temps de ranger les lignes, un
  // commentaire numéroté tient leur place ; il n'en reste pas d'autre.
  const entiers = [];
  const reste = source.replace(/<!--[\s\S]*?-->|<(pre|textarea)\b[^>]*>[\s\S]*?<\/\1>/gi,
    (morceau) => (morceau.startsWith('<!--') ? '' : `<!--${entiers.push(morceau) - 1}-->`));
  return rangerLesLignes(reste).replace(/<!--(\d+)-->/g, (_, rang) => entiers[Number(rang)]);
}

/** Épure un fichier selon son extension ; les autres sont rendus tels quels. */
export function epurer(nom, contenu) {
  if (nom.endsWith('.js')) {
    return epurerJs(contenu);
  }
  if (nom.endsWith('.css')) {
    return epurerCss(contenu);
  }
  return nom.endsWith('.html') ? epurerHtml(contenu) : contenu;
}
