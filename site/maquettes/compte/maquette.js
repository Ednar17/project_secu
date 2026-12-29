// Montre un état d'un écran à la fois, et change le thème. Rien n'est envoyé, lu ni gardé : pas de réseau, pas de stockage.
//
//   data-si="a b"      l'élément ne se voit que dans les états a et b
//   data-faute="a b"   le champ est marqué fautif dans ces états, et décrit par le message data-si qui le suit
//   data-vide="a b"    le champ perd son exemple dans ces états ; ce qu'on y a mis soi-même reste
//   data-suite="a"     l'envoi du formulaire, ou le bouton, mène à l'état a ; « autre.html#a » mène à un autre écran
//
// L'état est dans l'ancre de l'adresse (connexion.html#refus) ; sans ancre, c'est le premier du menu.

const menu = document.getElementById('etat');
const etats = [...menu.options].map((o) => o.value);
const compte = (noeud, attribut, etat) => noeud.getAttribute(attribut).split(' ').includes(etat);

function montrer(etat, deplacer) {
  menu.value = etat;
  for (const noeud of document.querySelectorAll('[data-si]')) {
    noeud.hidden = !compte(noeud, 'data-si', etat);
  }
  for (const champ of document.querySelectorAll('[data-faute]')) {
    const fautif = compte(champ, 'data-faute', etat);
    champ.toggleAttribute('aria-invalid', fautif);
    if (fautif) {
      champ.setAttribute('aria-invalid', 'true');
    }
  }
  for (const champ of document.querySelectorAll('[data-vide]')) {
    const vide = compte(champ, 'data-vide', etat);
    if (champ.type === 'radio') {
      champ.checked = !vide && document.querySelector(`input[name="${champ.name}"]:checked`) === null ? true : champ.checked && !vide;
    } else if (vide ? champ.value === champ.defaultValue : champ.value === '') {
      champ.value = vide ? '' : champ.defaultValue;
    }
  }
  // Aucun mot de passe ne reste dans un champ après un envoi, réussi ou non.
  for (const secret of document.querySelectorAll('input[type="password"]')) {
    secret.value = '';
  }
  if (deplacer) {
    (document.querySelector('[data-focus]:not([hidden])') ?? document.querySelector('h1')).focus();
  }
}

function aller(suite) {
  if (suite.includes('.html')) {
    location.href = suite;
  } else {
    location.hash = suite;
  }
}

const lire = () => (etats.includes(location.hash.slice(1)) ? location.hash.slice(1) : etats[0]);
menu.addEventListener('change', () => aller(menu.value));
addEventListener('hashchange', () => montrer(lire(), true));
document.addEventListener('submit', (evenement) => {
  evenement.preventDefault();
  aller(evenement.target.getAttribute('data-suite'));
});
document.addEventListener('click', (evenement) => {
  const bouton = evenement.target.closest('button[data-suite]');
  if (bouton !== null) {
    aller(bouton.getAttribute('data-suite'));
  }
});

const theme = document.getElementById('bouton-theme');
theme.addEventListener('click', () => {
  const clair = document.documentElement.getAttribute('data-theme') === 'sombre';
  document.documentElement.setAttribute('data-theme', clair ? 'clair' : 'sombre');
  theme.textContent = `Thème : ${clair ? 'clair' : 'sombre'}`;
});

montrer(lire(), false);
