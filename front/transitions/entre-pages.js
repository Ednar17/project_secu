// D'une page à l'autre avec un vrai chargement entre les deux : le sens du passage, et l'image qui voyage. À charger dans l'en-tête des
// deux pages, en script ordinaire et non en module (la page arrive avant qu'un module soit lu, et il serait trop tard) :
//
//   <link rel="stylesheet" href="transitions/entre-pages.css">      la toute première de l'en-tête : la feuille dit pourquoi
//   <script src="transitions/entre-pages.js"></script>
//   … puis jetons.css, transitions.css, et les autres
//
// L'image : deux pièces de théâtre dans deux salles, et un accessoire qui passe de l'une à l'autre. Les machinistes ne se voient jamais ;
// il faut donc que chacun sache, de son côté, quel objet est attendu. Ils ont la même règle, et la même adresse sur leur billet :
//
//   dans la page où il y a un choix       <a href="lieux/dunes.html"><span data-voyage="paysage"></span> Les dunes</a>
//   dans la page choisie                  <div data-voyage="paysage"></div>
//
// Un lien vers l'autre page contient l'objet : c'est lui. Aucun : ce sont les objets posés hors de tout lien. Et la page où l'on arrive
// sait ainsi le sens : si le choix est chez elle, on revient. Le mot de data-voyage est écrit dans le code du site, jamais tiré d'une donnée.
//
// Une page que Nervure construit n'a rien à montrer tant que son module n'a pas tourné : <script type="module" blocking="render" src="…">.
// Sans cela, le passage a lieu, mais l'image ne trouve pas sa place.
//
// Quand passer.js suffit : si le site change de vue sans changer de page. Ici, il n'y a rien à appeler, et rien à attendre : si le navigateur
// ne sait pas faire, ou si le lecteur demande moins de mouvement, le lien reste un lien.
(() => {
  const NOM = 'view-transition-name';
  const PERMIS = /^[a-z][a-z0-9-]*$/;
  /** Ce que CSS lirait autrement qu'un nom, et « root », que porte déjà la page entière. */
  const RESERVES = ['none', 'auto', 'root', 'match-element', 'inherit', 'initial', 'unset', 'revert', 'revert-layer', 'default'];
  const racine = document.documentElement;
  /** Ceux qui portent un nom en ce moment. @type {HTMLElement[]} */
  let nommes = [];

  const bouge = () => {
    const choix = racine.getAttribute('data-mouvement');
    return choix === null ? !window.matchMedia('(prefers-reduced-motion: reduce)').matches : choix !== 'non';
  };
  /** L'adresse sans son ancre : « page.html#avis » est la même page. @param {string | null | undefined} adresse */
  const page = (adresse) => adresse?.split('#')[0];

  function rendreLesNoms() {
    nommes.forEach((element) => element.style.removeProperty(NOM));
    nommes = [];
    racine.removeAttribute('data-sens');
  }

  /** Nomme ce qui voyage entre cette page et `autre`, et dit si le choix est dans cette page. @param {string | null | undefined} autre */
  function nommer(autre) {
    /** @type {HTMLElement[]} */
    const objets = [...document.querySelectorAll('[data-voyage]')].map((objet) => /** @type {HTMLElement} */ (objet));
    /** @param {HTMLElement} objet */
    const vers = (objet) => page(/** @type {HTMLAnchorElement | null} */ (objet.closest('a[href]'))?.href);
    const choix = objets.some((objet) => vers(objet) !== undefined && vers(objet) === page(autre));
    const pris = new Set(RESERVES);
    for (const objet of objets.filter((o) => vers(o) === (choix ? page(autre) : undefined))) {
      const nom = objet.getAttribute('data-voyage') ?? '';
      // Deux fois le même nom, et le navigateur renonce à tout le passage : le premier l'emporte.
      if (PERMIS.test(nom) && !pris.has(nom)) {
        pris.add(nom);
        objet.style.setProperty(NOM, nom);
        nommes.push(objet);
      }
    }
    return choix;
  }

  /** @param {ViewTransition | null} passage @param {NavigationActivation | null | undefined} trajet @param {string | null | undefined} autre */
  function preparer(passage, trajet, autre) {
    // Une page que le navigateur avait gardée revient avec les noms du départ.
    rendreLesNoms();
    if (!passage) {
      return;
    }
    if (!bouge()) {
      passage.ready.catch(() => {});
      passage.skipTransition();
      return;
    }
    const choix = nommer(autre);
    // « Précédent » et « Suivant » : leur rang le dit. Un lien ordinaire : on revient si l'on retrouve le choix. Une page rechargée ne va nulle part.
    if (trajet?.navigationType === 'traverse' || trajet?.navigationType === 'push') {
      const recule = trajet.navigationType === 'push' ? choix : (trajet.entry?.index ?? 0) < (trajet.from?.index ?? 0);
      racine.setAttribute('data-sens', recule ? 'revenir' : 'avancer');
    }
    // Sauté par le navigateur (page trop lente, fenêtre redimensionnée) : ce n'est une faute pour personne.
    passage.ready.catch(() => {});
    passage.finished.then(rendreLesNoms, rendreLesNoms);
  }

  // La page d'arrivée doit savoir d'où l'on vient. Le navigateur le sait, mais se tait si le site demande la discrétion (« Referrer-Policy:
  // no-referrer », la politique des nôtres). On se laisse donc un mot, dans la mémoire de cet onglet, lu une fois et jeté.
  const MOT = 'nervure-page-quittee';
  function laisserUnMot() {
    try {
      sessionStorage.setItem(MOT, page(location.href) ?? '');
    } catch {
      // Pas de mémoire : il reste ce que dit le navigateur.
    }
  }
  function lireLeMot() {
    try {
      const mot = sessionStorage.getItem(MOT);
      sessionStorage.removeItem(MOT);
      return mot;
    } catch {
      return null;
    }
  }

  // Ces deux annonces n'existent que dans les navigateurs qui savent faire ; ailleurs, elles n'arrivent jamais.
  window.addEventListener('pageswap', ({ viewTransition, activation }) => {
    if (viewTransition) {
      laisserUnMot();
    }
    preparer(viewTransition, activation, activation?.entry?.url);
  });
  window.addEventListener('pagereveal', ({ viewTransition }) => {
    const trajet = window.navigation?.activation;
    preparer(viewTransition, trajet, lireLeMot() ?? trajet?.from?.url);
  });
})();
