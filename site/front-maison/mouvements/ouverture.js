// Le thème et le mouvement choisis à la dernière visite, posés avant la première image. À charger dans l'en-tête, en script ordinaire
// et non en module (un module attend, et une page claire s'ouvrirait sur un éclair sombre) :
//
//   <html lang="fr" data-theme="sombre">
//   <script src="mouvements/ouverture.js" data-cle="mon-site-"></script>
//
// L'image : le concierge qui remet la pièce comme on l'avait laissée, avant qu'on ouvre la porte. `data-cle` est le début du nom sous
// lequel le site range les deux choix (« mon-site-theme », « mon-site-mouvement ») ; garderLeReglage(), dans reglages.js, les écrit.
// Rien de gardé, ou un mot inconnu : <html> reste comme la page l'a écrit.
(() => {
  const CONNUS = { theme: ['sombre', 'clair', 'auto'], mouvement: ['oui', 'non'] };
  // Les mots d'avant décembre 2026 sur nos sites : le choix du lecteur reste le sien.
  /** @type {Record<string, string>} */
  const ANCIENS = { dark: 'sombre', light: 'clair', arrete: 'non' };
  const cle = document.currentScript?.getAttribute('data-cle') ?? '';
  for (const [nom, mots] of Object.entries(CONNUS)) {
    try {
      const garde = localStorage.getItem(cle + nom);
      const choix = garde !== null && Object.hasOwn(ANCIENS, garde) ? ANCIENS[garde] : garde;
      if (choix !== null && mots.includes(choix)) {
        document.documentElement.setAttribute(`data-${nom}`, choix);
      }
    } catch {
      // Pas de mémoire dans ce navigateur : la page garde ses réglages d'origine.
    }
  }
})();
