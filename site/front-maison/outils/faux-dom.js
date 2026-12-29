// Un faux DOM qui compte : il imite ce dont nos pages se servent et relève chaque nœud créé, inséré, déplacé ou retiré,
// chaque attribut posé, chaque écouteur attaché. Il sert aux essais sans navigateur et aux mesures de travail.
//
// Il est volontairement strict : une fonction qu'il ne connaît pas n'existe pas, et les puits interdits (HTML brut,
// attributs on… et style) lèvent une erreur. Il ne remplace pas un navigateur : ni mise en page, ni politique de
// sécurité, ni lecteur d'écran. Pour partir de la vraie page d'un site : ouvrirLaPage() (lire-html.js).

import { NOMS_DU_DOCUMENT, NOMS_DU_FORMULAIRE } from './noms-pris.js';

const ZERO = Object.freeze({
  elements: 0, textes: 0, commentaires: 0, clones: 0, insertions: 0, deplacements: 0, retraits: 0, attributs: 0,
  attributsRetires: 0, textesChanges: 0, ecouteurs: 0, ecouteursRetires: 0,
});

// Les champs d'un élément du faux DOM ; tout autre vient d'une page qui a posé une propriété qu'il ne connaît pas.
const CONNUS = new Set(['ecouteurs', 'parentNode', 'childNodes', 'attributs', 'styles', 'namespaceURI', 'localName', 'nodeName',
  'tagName', 'valeurSaisie', 'estCoche', 'releve']);

export const ESPACE_HTML = 'http://www.w3.org/1999/xhtml';
/** Les éléments qui n'ont jamais de contenu, ni donc de balise de fin. */
export const SANS_FIN = new Set(['input', 'br', 'hr', 'img', 'wbr', 'col', 'source', 'link', 'meta']);
const FOCUSABLES = new Set(['button', 'input', 'select', 'textarea', 'summary']);

function puits(nom) {
  return () => {
    throw new Error(`Puits interdit : ${nom}.`);
  };
}

/**
 * Ce que la page voit sous le nom `Document` ou `HTMLFormElement` : « 'click' in HTMLFormElement.prototype » y répond comme dans un
 * navigateur, sans donner au faux formulaire une fonction `click` qu'il n'a pas.
 */
function facade(Classe, noms) {
  const vue = function interdit() {
    throw new TypeError('Illegal constructor');
  };
  vue.prototype = new Proxy(Classe.prototype, { has: (cible, nom) => noms.has(nom) || Reflect.has(cible, nom) });
  return Object.defineProperty(vue, Symbol.hasInstance, { value: (objet) => objet instanceof Classe });
}

function lireSelecteur(selecteur) {
  // Une virgule ou une espace entre guillemets fait partie de la valeur cherchée.
  const couper = (texte, separateur) => texte.match(new RegExp(`(?:[^${separateur}"]|"[^"]*")+`, 'g')) ?? [];
  return couper(selecteur, ',').map((groupe) => couper(groupe, '\\s').map((morceau) => {
    const m = /^([a-z][a-z0-9]*|\*)?((?:#[\w-]+|\.[\w-]+|\[[\w-]+(?:="[^"]*")?\])*)$/i.exec(morceau);
    if (m === null || morceau === '') {
      throw new Error(`Sélecteur non géré par le faux DOM : ${selecteur}`);
    }
    const conditions = [...m[2].matchAll(/#([\w-]+)|\.([\w-]+)|\[([\w-]+)(?:="([^"]*)")?\]/g)];
    return (n) => (m[1] === undefined || m[1] === '*' || n.localName === m[1].toLowerCase())
      && conditions.every(([, id, classe, attribut, valeur]) => {
        if (id !== undefined) {
          return n.id === id;
        }
        if (classe !== undefined) {
          return n.classList.contains(classe);
        }
        return valeur === undefined ? n.hasAttribute(attribut) : n.getAttribute(attribut) === valeur;
      });
  }));
}

/**
 * Crée un faux document neuf, avec ses compteurs. `moveBefore: false` imite un navigateur qui ne l'a pas (Safari).
 * `styles: true` permet `noeud.style.left = …`, que la politique stricte permet aussi (l'attribut `style`, non) : à
 * demander exprès, pour qu'un site qui n'en a pas besoin s'aperçoive qu'il en pose. `creerPinceau` (faux-pinceau.js) :
 * ce qui tient le crayon dans un <canvas> ; ses ordres se relisent dans `toile.releve`.
 */
export function creerFauxDom({ moveBefore = true, styles = false, creerPinceau = null } = {}) {
  const compteurs = { ...ZERO };
  let actif = null;

  /** Joue une action et rend ce qu'elle a coûté : { compte, valeur }. Une action asynchrone rend une promesse. */
  function compter(action) {
    const avant = { ...compteurs };
    const clore = (valeur) => {
      const compte = {};
      for (const cle of Object.keys(ZERO)) {
        compte[cle] = compteurs[cle] - avant[cle];
      }
      compte.crees = compte.elements + compte.textes + compte.commentaires;
      return { compte, valeur };
    };
    const valeur = action();
    return typeof valeur?.then === 'function' ? valeur.then(clore) : clore(valeur);
  }

  class FauxEvenement {
    constructor(type, { bubbles = true, ...reste } = {}) {
      Object.assign(this, { type, bubbles, target: null, currentTarget: null, defaultPrevented: false, arrete: false },
        reste);
    }

    preventDefault() {
      this.defaultPrevented = true;
    }

    stopPropagation() {
      this.arrete = true;
    }
  }

  // Ceux qu'un site fabrique lui-même : comme dans le navigateur, ils ne remontent que si on le demande.
  class EvenementDuSite extends FauxEvenement {
    constructor(type, options = {}) {
      super(type, { bubbles: false, ...options });
    }
  }

  class EvenementDetaille extends EvenementDuSite {
    constructor(type, options = {}) {
      super(type, { detail: null, ...options });
    }
  }

  class FauxCible {
    ecouteurs = new Map();

    addEventListener(type, fonction, { signal } = {}) {
      const liste = this.ecouteurs.get(type) ?? [];
      if (!liste.includes(fonction) && signal?.aborted !== true) {
        this.ecouteurs.set(type, [...liste, fonction]);
        compteurs.ecouteurs += 1;
        signal?.addEventListener('abort', () => this.removeEventListener(type, fonction));
      }
    }

    removeEventListener(type, fonction) {
      const liste = this.ecouteurs.get(type) ?? [];
      if (liste.includes(fonction)) {
        this.ecouteurs.set(type, liste.filter((f) => f !== fonction));
        compteurs.ecouteursRetires += 1;
      }
    }

    dispatchEvent(evenement) {
      propager(this, evenement);
      return !evenement.defaultPrevented;
    }
  }

  /** Fait remonter un événement d'une cible vers ses ancêtres, puis la fenêtre ; rend ce que les écouteurs ont rendu. */
  function propager(cible, evenement) {
    evenement.target = cible;
    const rendus = [];
    const audessus = (n) => (n === document ? fenetre : n.parentNode);
    for (let n = cible; n !== null && n !== undefined; n = evenement.bubbles ? audessus(n) : null) {
      evenement.currentTarget = n;
      for (const fonction of n.ecouteurs.get(evenement.type) ?? []) {
        rendus.push(fonction.call(n, evenement));
      }
      if (evenement.arrete) {
        break;
      }
    }
    return rendus;
  }

  /** Déclenche un événement et attend les écouteurs asynchrones ; rend l'événement. */
  async function declencher(cible, type, details = {}) {
    const evenement = new FauxEvenement(type, details);
    await Promise.all(propager(cible, evenement));
    return evenement;
  }

  class FauxNoeud extends FauxCible {
    parentNode = null;

    childNodes = [];

    get ownerDocument() {
      return document;
    }

    get firstChild() {
      return this.childNodes[0] ?? null;
    }

    get lastChild() {
      return this.childNodes[this.childNodes.length - 1] ?? null;
    }

    get nextSibling() {
      return this.parentNode?.childNodes[this.parentNode.childNodes.indexOf(this) + 1] ?? null;
    }

    get previousSibling() {
      return this.parentNode?.childNodes[this.parentNode.childNodes.indexOf(this) - 1] ?? null;
    }

    getRootNode() {
      let n = this;
      while (n.parentNode !== null) {
        n = n.parentNode;
      }
      return n;
    }

    get isConnected() {
      return this.getRootNode() === document;
    }

    contains(autre) {
      for (let n = autre; n !== null; n = n.parentNode) {
        if (n === this) {
          return true;
        }
      }
      return false;
    }

    remove() {
      if (this.parentNode !== null) {
        if (!(this.parentNode instanceof FauxFragment)) {
          compteurs.retraits += 1;
        }
        detacher(this);
      }
    }
  }

  /** Change le nœud qui a le focus et prévient l'ancien puis le nouveau, tout de suite, comme le fait une vraie page. */
  function donnerLeFocus(nouveau) {
    const ancien = actif;
    actif = nouveau;
    if (ancien !== null) {
      propager(ancien, new FauxEvenement('blur', { bubbles: false }));
      propager(ancien, new FauxEvenement('focusout'));
    }
    if (nouveau !== null) {
      propager(nouveau, new FauxEvenement('focus', { bubbles: false }));
      propager(nouveau, new FauxEvenement('focusin'));
    }
  }

  /**
   * Sort un nœud de son parent. S'il portait le focus (lui ou un descendant), le focus retombe sur la page. Chrome
   * (vérifié : 156) prévient alors les écouteurs au milieu du retrait, le nœud étant encore en place ; Firefox et
   * Safari se taisent. On imite le cas difficile.
   */
  function detacher(noeud, enDouceur = false) {
    const parent = noeud.parentNode;
    if (!enDouceur && actif !== null && noeud.contains(actif)) {
      donnerLeFocus(null);
      if (noeud.parentNode !== parent) {
        throw new Error('Un écouteur de « blur » a déplacé le nœud pendant son retrait.');
      }
    }
    parent.childNodes.splice(parent.childNodes.indexOf(noeud), 1);
    noeud.parentNode = null;
  }

  function enNoeud(chose) {
    return chose instanceof FauxNoeud ? chose : document.createTextNode(String(chose));
  }

  class FauxParent extends FauxNoeud {
    get textContent() {
      return this.childNodes.map((n) => (n instanceof FauxCommentaire ? '' : n.textContent)).join('');
    }

    set textContent(texte) {
      for (const enfant of [...this.childNodes]) {
        enfant.remove();
      }
      if (String(texte ?? '') !== '') {
        this.append(document.createTextNode(texte));
      }
    }

    insertBefore(noeud, repere) {
      return poser(this, noeud, repere, false);
    }

    appendChild(noeud) {
      return poser(this, noeud, null, false);
    }

    append(...choses) {
      for (const chose of choses) {
        poser(this, enNoeud(chose), null, false);
      }
    }

    replaceChildren(...choses) {
      const nouveaux = choses.map(enNoeud);
      const gardes = new Set(nouveaux);
      for (const ancien of [...this.childNodes]) {
        if (!gardes.has(ancien)) {
          ancien.remove();
        }
      }
      for (const n of nouveaux) {
        poser(this, n, null, false);
      }
    }

    removeChild(noeud) {
      if (noeud.parentNode !== this) {
        throw new Error('Ce nœud n’est pas un enfant.');
      }
      noeud.remove();
      return noeud;
    }

    * descendants() {
      for (const n of this.childNodes) {
        yield n;
        if (n instanceof FauxParent) {
          yield* n.descendants();
        }
      }
    }

    querySelectorAll(selecteur) {
      const groupes = lireSelecteur(selecteur);
      return [...this.descendants()].filter((n) => n instanceof FauxElement && correspond(n, groupes));
    }

    querySelector(selecteur) {
      const groupes = lireSelecteur(selecteur);
      for (const n of this.descendants()) {
        if (n instanceof FauxElement && correspond(n, groupes)) {
          return n;
        }
      }
      return null;
    }

    get children() {
      return this.childNodes.filter((n) => n instanceof FauxElement);
    }

    get firstElementChild() {
      return this.children[0] ?? null;
    }
  }

  function correspond(noeud, groupes) {
    return groupes.some((morceaux) => {
      if (!morceaux[morceaux.length - 1](noeud)) {
        return false;
      }
      let reste = morceaux.length - 2;
      for (let n = noeud.parentNode; reste >= 0 && n instanceof FauxElement; n = n.parentNode) {
        if (morceaux[reste](n)) {
          reste -= 1;
        }
      }
      return reste < 0;
    });
  }

  function poser(parent, noeud, repere, enDouceur) {
    if (noeud.contains(parent)) {
      throw new Error('Un nœud ne peut pas entrer dans lui-même : c’est son ancêtre.');
    }
    if (repere !== null && repere !== undefined && repere.parentNode !== parent) {
      throw new Error('Le repère n’est pas un enfant de ce parent.');
    }
    if (noeud instanceof FauxFragment) {
      for (const n of [...noeud.childNodes]) {
        poser(parent, n, repere, enDouceur);
      }
      return noeud;
    }
    if (repere === noeud) {
      repere = noeud.nextSibling;
    }
    const etaitPlace = noeud.parentNode !== null && !(noeud.parentNode instanceof FauxFragment);
    const seraPlace = !(parent instanceof FauxFragment);
    if (etaitPlace) {
      compteurs[seraPlace ? 'deplacements' : 'retraits'] += 1;
    } else if (seraPlace) {
      compteurs.insertions += 1;
    }
    if (noeud.parentNode !== null) {
      detacher(noeud, enDouceur);
    }
    const rang = repere === null || repere === undefined ? parent.childNodes.length : parent.childNodes.indexOf(repere);
    parent.childNodes.splice(rang, 0, noeud);
    noeud.parentNode = parent;
    return noeud;
  }

  if (moveBefore) {
    // Le vrai : déplacer sans retirer, donc sans perdre le focus ; seulement entre deux places du même arbre.
    FauxParent.prototype.moveBefore = function deplacerEnDouceur(noeud, repere) {
      if (noeud.getRootNode() !== this.getRootNode()) {
        throw new Error('moveBefore : le nœud n’est pas dans le même arbre.');
      }
      poser(this, noeud, repere, true);
    };
  }

  class FauxTexte extends FauxNoeud {
    nodeName = '#text';

    get nodeType() {
      return 3;
    }

    constructor(texte) {
      super();
      this.contenu = String(texte);
      compteurs.textes += 1;
    }

    get data() {
      return this.contenu;
    }

    set data(texte) {
      this.contenu = String(texte);
      compteurs.textesChanges += 1;
    }

    get textContent() {
      return this.contenu;
    }

    set textContent(texte) {
      this.data = texte;
    }

    cloneNode() {
      compteurs.clones += 1;
      return new FauxTexte(this.contenu);
    }
  }

  class FauxCommentaire extends FauxNoeud {
    nodeName = '#comment';

    get nodeType() {
      return 8;
    }

    constructor(texte) {
      super();
      this.data = String(texte);
      compteurs.commentaires += 1;
    }

    get textContent() {
      return this.data;
    }

    cloneNode() {
      compteurs.clones += 1;
      return new FauxCommentaire(this.data);
    }
  }

  class FauxFragment extends FauxParent {
    nodeName = '#document-fragment';

    get nodeType() {
      return 11;
    }
  }

  class FauxElement extends FauxParent {
    attributs = new Map();

    constructor(nom, espace = ESPACE_HTML) {
      super();
      this.namespaceURI = espace;
      this.localName = espace === ESPACE_HTML ? String(nom).toLowerCase() : String(nom);
      this.nodeName = espace === ESPACE_HTML ? this.localName.toUpperCase() : this.localName;
      this.tagName = this.nodeName;
      compteurs.elements += 1;
    }

    get nodeType() {
      return 1;
    }

    getAttribute(nom) {
      return this.attributs.get(nom) ?? null;
    }

    hasAttribute(nom) {
      return this.attributs.has(nom);
    }

    getAttributeNames() {
      return [...this.attributs.keys()];
    }

    setAttribute(nom, valeur) {
      if (/^on/i.test(nom) || nom.toLowerCase() === 'style') {
        puits(`attribut ${nom}`)();
      }
      this.attributs.set(nom, String(valeur));
      compteurs.attributs += 1;
    }

    removeAttribute(nom) {
      if (this.attributs.delete(nom)) {
        compteurs.attributsRetires += 1;
      }
    }

    get id() {
      return this.getAttribute('id') ?? '';
    }

    set id(valeur) {
      this.setAttribute('id', valeur);
    }

    get className() {
      return this.getAttribute('class') ?? '';
    }

    set className(valeur) {
      this.setAttribute('class', valeur);
    }

    get classList() {
      const mots = () => this.className.split(/\s+/).filter((m) => m !== '');
      const ecrire = (liste) => {
        this.className = [...new Set(liste)].join(' ');
      };
      return {
        contains: (mot) => mots().includes(mot),
        add: (...ajouts) => ecrire([...mots(), ...ajouts]),
        remove: (...retraits) => ecrire(mots().filter((m) => !retraits.includes(m))),
        toggle: (mot, force = !mots().includes(mot)) => {
          if (force !== mots().includes(mot)) {
            ecrire(force ? [...mots(), mot] : mots().filter((m) => m !== mot));
          }
          return force;
        },
      };
    }

    get dataset() {
      const enAttribut = (cle) => `data-${cle.replace(/[A-Z]/g, (l) => `-${l.toLowerCase()}`)}`;
      return new Proxy({}, {
        get: (_, cle) => this.attributs.get(enAttribut(cle)),
        set: (_, cle, valeur) => {
          this.setAttribute(enAttribut(cle), valeur);
          return true;
        },
        deleteProperty: (_, cle) => {
          this.removeAttribute(enAttribut(cle));
          return true;
        },
      });
    }

    get style() {
      if (!styles) {
        puits('style')();
      }
      this.styles ??= new Map();
      const enPropriete = (nom) => nom.replace(/[A-Z]/g, (l) => `-${l.toLowerCase()}`);
      const poses = this.styles;
      const outils = {
        setProperty: (nom, valeur) => poses.set(nom, String(valeur)),
        getPropertyValue: (nom) => poses.get(nom) ?? '',
        removeProperty: (nom) => poses.delete(nom),
      };
      return new Proxy(outils, {
        get: (_, nom) => outils[nom] ?? poses.get(enPropriete(nom)) ?? '',
        set(_, nom, valeur) {
          poses.set(enPropriete(nom), String(valeur));
          return true;
        },
      });
    }

    focus() {
      const recevable = FOCUSABLES.has(this.localName) || this.hasAttribute('tabindex')
        || (this.localName === 'a' && this.hasAttribute('href'));
      if (this.isConnected && recevable && actif !== this) {
        donnerLeFocus(this);
      }
    }

    blur() {
      if (actif === this) {
        donnerLeFocus(null);
      }
    }

    closest(selecteur) {
      const groupes = lireSelecteur(selecteur);
      for (let n = this; n instanceof FauxElement; n = n.parentNode) {
        if (correspond(n, groupes)) {
          return n;
        }
      }
      return null;
    }

    matches(selecteur) {
      return correspond(this, lireSelecteur(selecteur));
    }

    cloneNode(profond = false) {
      const clone = fabriquer(this.localName, this.namespaceURI);
      compteurs.clones += 1;
      clone.attributs = new Map(this.attributs);
      if (profond) {
        for (const enfant of this.childNodes) {
          const copie = enfant.cloneNode(true);
          copie.parentNode = clone;
          clone.childNodes.push(copie);
        }
      }
      return clone;
    }

    scrollIntoView() {}

    scrollBy() {}
  }

  for (const nom of ['hidden', 'disabled', 'required', 'open', 'inert']) {
    Object.defineProperty(FauxElement.prototype, nom, {
      get() {
        return this.hasAttribute(nom);
      },
      set(valeur) {
        if (valeur) {
          this.setAttribute(nom, '');
        } else {
          this.removeAttribute(nom);
        }
      },
    });
  }
  for (const nom of ['name', 'title', 'lang', 'dir']) {
    Object.defineProperty(FauxElement.prototype, nom, {
      get() {
        return this.getAttribute(nom) ?? '';
      },
      set(valeur) {
        this.setAttribute(nom, valeur);
      },
    });
  }
  for (const nom of ['innerHTML', 'outerHTML', 'srcdoc']) {
    Object.defineProperty(FauxElement.prototype, nom, { get: puits(nom), set: puits(nom) });
  }
  for (const nom of ['insertAdjacentHTML', 'setHTMLUnsafe']) {
    FauxElement.prototype[nom] = puits(nom);
  }

  /** Ce qu'un formulaire a en propre : de quoi vérifier qu'un champ ne le cache pas (« <input name="submit"> »). */
  class FauxFormulaire extends FauxElement {
    submit() {}

    reset() {}

    get elements() {
      return this.querySelectorAll('input');
    }
  }

  /** Un bouton, une option : leur valeur est leur attribut. */
  class FauxPorteur extends FauxElement {
    get value() {
      return this.getAttribute('value') ?? (this.localName === 'option' ? this.textContent : '');
    }

    set value(valeur) {
      this.setAttribute('value', valeur);
    }
  }

  /** Un champ de texte : sa valeur suit l'attribut (ou le texte) tant que rien ne l'a changée. */
  class FauxChamp extends FauxElement {
    valeurSaisie = null;

    get value() {
      return this.valeurSaisie ?? (this.localName === 'textarea' ? this.textContent : this.getAttribute('value') ?? '');
    }

    set value(valeur) {
      this.valeurSaisie = String(valeur ?? '');
    }
  }

  class FauxMenu extends FauxElement {
    valeurSaisie = null;

    get value() {
      return this.valeurSaisie ?? this.querySelector('option')?.value ?? '';
    }

    set value(valeur) {
      const texte = String(valeur ?? '');
      this.valeurSaisie = this.querySelectorAll('option').some((o) => o.value === texte) ? texte : '';
    }
  }

  class FauxSaisie extends FauxChamp {
    estCoche = null;

    get valueAsNumber() {
      return ['number', 'range'].includes(this.getAttribute('type')) && this.value !== '' ? Number(this.value) : NaN;
    }

    get checked() {
      return this.estCoche ?? this.hasAttribute('checked');
    }

    set checked(valeur) {
      this.estCoche = Boolean(valeur);
      const nom = this.getAttribute('name');
      if (this.estCoche && this.getAttribute('type') === 'radio' && nom !== null) {
        // Un seul bouton radio coché par groupe.
        const racine = this.getRootNode();
        for (const autre of racine instanceof FauxParent ? racine.querySelectorAll('input[type="radio"]') : []) {
          if (autre !== this && autre.getAttribute('name') === nom) {
            autre.estCoche = false;
          }
        }
      }
    }
  }

  /** Une toile : sa taille est dans ses attributs, et son pinceau note les ordres au lieu de peindre. */
  class FauxToile extends FauxElement {
    releve = null;

    getContext(sorte) {
      if (creerPinceau === null || sorte !== '2d') {
        throw new Error(`Ce faux DOM n’a pas de pinceau « ${sorte} » : creerFauxDom({ creerPinceau }) en donne un, en 2d.`);
      }
      this.releve ??= creerPinceau({ canvas: this });
      return this.releve.pinceau;
    }
  }
  for (const [nom, parDefaut] of [['width', 300], ['height', 150]]) {
    Object.defineProperty(FauxToile.prototype, nom, {
      get() {
        return Number(this.getAttribute(nom) ?? parDefaut);
      },
      set(valeur) {
        this.setAttribute(nom, valeur);
      },
    });
  }

  const SORTES = new Map([['form', FauxFormulaire], ['button', FauxPorteur], ['option', FauxPorteur], ['textarea', FauxChamp],
    ['select', FauxMenu], ['input', FauxSaisie], ['canvas', FauxToile]]);

  function fabriquer(nom, espace = ESPACE_HTML) {
    const Sorte = espace === ESPACE_HTML ? SORTES.get(String(nom).toLowerCase()) ?? FauxElement : FauxElement;
    return new Sorte(nom, espace);
  }

  class FauxDocument extends FauxParent {
    nodeName = '#document';

    get nodeType() {
      return 9;
    }

    title = '';

    get cookie() {
      return '';
    }

    createElement(nom) {
      return fabriquer(nom);
    }

    createElementNS(espace, nom) {
      return fabriquer(nom, espace);
    }

    createTextNode(texte) {
      return new FauxTexte(texte);
    }

    createComment(texte) {
      return new FauxCommentaire(texte);
    }

    createDocumentFragment() {
      return new FauxFragment();
    }

    importNode(noeud, profond = false) {
      return noeud.cloneNode(profond);
    }

    getElementById(id) {
      for (const n of this.descendants()) {
        if (n instanceof FauxElement && n.id === id) {
          return n;
        }
      }
      return null;
    }

    get activeElement() {
      return actif ?? this.body;
    }
  }

  const document = new FauxDocument();
  document.documentElement = new FauxElement('html');
  document.body = new FauxElement('body');
  document.append(document.documentElement);
  document.documentElement.append(document.body);

  const fenetre = new FauxCible();
  Object.assign(fenetre, {
    document, location: { hash: '' }, scrollX: 0, scrollY: 0, scrollTo: () => {}, parentNode: null,
  });
  Object.assign(compteurs, ZERO);

  /** Met ce faux DOM à la place des variables globales du navigateur ; rend de quoi les retirer. */
  function installer() {
    const poses = {
      window: fenetre, document, location: fenetre.location, Node: FauxNoeud, Element: FauxElement, Text: FauxTexte,
      Comment: FauxCommentaire, DocumentFragment: FauxFragment, Document: facade(FauxDocument, NOMS_DU_DOCUMENT),
      HTMLFormElement: facade(FauxFormulaire, NOMS_DU_FORMULAIRE),
      Event: EvenementDuSite, CustomEvent: EvenementDetaille, EventTarget: FauxCible,
    };
    const avant = Object.keys(poses).map((nom) => [nom, Object.getOwnPropertyDescriptor(globalThis, nom)]);
    for (const [nom, valeur] of Object.entries(poses)) {
      Object.defineProperty(globalThis, nom, { value: valeur, configurable: true, writable: true });
    }
    return () => {
      for (const [nom, description] of avant) {
        if (description === undefined) {
          delete globalThis[nom];
        } else {
          Object.defineProperty(globalThis, nom, description);
        }
      }
    };
  }

  return {
    document, window: fenetre, compteurs, compter, declencher, installer, Evenement: FauxEvenement, Node: FauxNoeud,
    Element: FauxElement, Text: FauxTexte, Comment: FauxCommentaire, DocumentFragment: FauxFragment,
  };
}

/**
 * Une page en texte, pour comparer deux versions : une balise par ligne, attributs rangés par nom, valeur et case
 * cochée des champs comprises. Les commentaires et les textes vides (les repères du noyau) ne comptent pas, ni
 * l'indentation du fichier HTML, et deux textes voisins n'en font qu'un, comme à l'œil.
 */
export function enTexte(noeud, retrait = '') {
  if (noeud.nodeName === '#text') {
    return `${retrait}"${noeud.data}"\n`;
  }
  let ouvrante = '';
  if (noeud.localName !== undefined) {
    const inconnues = Object.keys(noeud).filter((nom) => !CONNUS.has(nom));
    if (inconnues.length > 0) {
      throw new Error(`Propriété que le faux DOM ne connaît pas, sur <${noeud.localName}> : ${inconnues.join(', ')}.`);
    }
    const attributs = noeud.getAttributeNames().sort().map((nom) => ` ${nom}="${noeud.getAttribute(nom)}"`);
    if (['input', 'select', 'textarea'].includes(noeud.localName)) {
      attributs.push(` (valeur "${noeud.value}"${noeud.checked ? ', coché' : ''})`);
    }
    if (noeud.styles?.size > 0) {
      attributs.push(` (style ${[...noeud.styles].map(([nom, valeur]) => `${nom}: ${valeur}`).sort().join(' ; ')})`);
    }
    ouvrante = `${retrait}<${noeud.localName}${attributs.join('')}>\n`;
    if (SANS_FIN.has(noeud.localName)) {
      return ouvrante;
    }
  }
  let corps = '';
  let texte = '';
  const poserLeTexte = () => {
    const visible = texte.replace(/[ \t]*\n[ \t\n]*/g, '\n').replace(/^\n|\n$/g, '').replace(/\n/g, ' ');
    if (visible !== '') {
      corps += `${retrait}  "${visible}"\n`;
    }
    texte = '';
  };
  for (const enfant of noeud.childNodes) {
    if (enfant.nodeName === '#text') {
      texte += enfant.data;
    } else if (enfant.nodeName !== '#comment') {
      poserLeTexte();
      corps += enTexte(enfant, `${retrait}  `);
    }
  }
  poserLeTexte();
  return ouvrante + corps;
}
