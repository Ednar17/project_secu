// Les onglets, la langue et le thème de la documentation. Aucun texte n'est écrit d'ici : tout est déjà dans la page.
// Sans ce script, les trois parties se lisent l'une après l'autre, en anglais.
'use strict';

const racine = document.documentElement;
const onglets = [...document.querySelectorAll('[role="tab"]')];
const nomDe = (onglet) => onglet.getAttribute('aria-controls');

// Un navigateur peut refuser la mémoire (page ouverte depuis le disque, navigation privée) : les réglages valent alors pour cette page.
function retenir(cle, valeur) {
  try {
    localStorage.setItem(cle, valeur);
  } catch { /* rien à faire */ }
}
function relire(cle, permises) {
  try {
    const valeur = localStorage.getItem(cle);
    return permises.includes(valeur) ? valeur : permises[0];
  } catch {
    return permises[0];
  }
}

function montrer(nom) {
  const choisi = onglets.find((o) => nomDe(o) === nom) ?? onglets[0];
  for (const o of onglets) {
    const actif = o === choisi;
    o.setAttribute('aria-selected', String(actif));
    o.tabIndex = actif ? 0 : -1;
    document.getElementById(nomDe(o)).hidden = !actif;
  }
}

function aller(onglet) {
  const adresse = `#${nomDe(onglet)}`;
  if (location.hash !== adresse) {
    history.pushState(null, '', adresse);
  }
  montrer(nomDe(onglet));
  // Changer d'onglet en bas de page ramène au début de la nouvelle partie.
  const panneau = document.getElementById(nomDe(onglet));
  if (panneau.getBoundingClientRect().top < 0) {
    panneau.scrollIntoView();
  }
}

function parler(langue) {
  racine.lang = langue;
  const liste = document.querySelector('[role="tablist"]');
  liste.setAttribute('aria-label', liste.getAttribute(`data-label-${langue}`));
  for (const image of document.querySelectorAll('img')) {
    image.alt = image.getAttribute(`data-alt-${langue}`);
  }
}

onglets.forEach((onglet, i) => {
  onglet.addEventListener('click', (e) => {
    if (e.ctrlKey || e.metaKey || e.shiftKey) {
      return;
    }
    e.preventDefault();
    aller(onglet);
  });
  onglet.addEventListener('keydown', (e) => {
    const n = onglets.length;
    const vers = { ArrowRight: (i + 1) % n, ArrowLeft: (i + n - 1) % n, Home: 0, End: n - 1, ' ': i }[e.key];
    if (vers === undefined || e.ctrlKey || e.altKey || e.metaKey) {
      return;
    }
    e.preventDefault();
    aller(onglets[vers]);
    onglets[vers].focus();
  });
});
const selonLAdresse = () => montrer(location.hash.slice(1));
window.addEventListener('popstate', selonLAdresse);
window.addEventListener('hashchange', selonLAdresse);

document.getElementById('langue').addEventListener('click', () => {
  parler(racine.lang === 'en' ? 'fr' : 'en');
  retenir('docs-langue', racine.lang);
});
document.getElementById('theme').addEventListener('click', () => {
  racine.dataset.theme = racine.dataset.theme === 'sombre' ? 'clair' : 'sombre';
  retenir('docs-theme', racine.dataset.theme);
});

parler(relire('docs-langue', ['en', 'fr']));
racine.dataset.theme = relire('docs-theme', ['sombre', 'clair']);
selonLAdresse();
