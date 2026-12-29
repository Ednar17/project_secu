// Critiques d'EXEMPLE, écrites pour la démonstration : elles montrent le site, elles ne disent rien de l'avis
// d'un public réel. Chacune porte `exemple: true` et est signée par un compte fictif évident (compte-demo-1 à
// compte-demo-6) ; la page les marque « exemple de démonstration ». Les textes qui révèlent l'intrigue restent
// vagues et sont marqués `divulgache: true` (masqués par défaut).

function exemple(id, oeuvre, auteur, date, note, criteres, divulgache, texte) {
  const [scenario, interpretation, imageSon, rythme] = criteres;
  return Object.freeze({
    id, oeuvre, auteur, exemple: true, date, modifieeLe: null, note,
    criteres: Object.freeze({ scenario, interpretation, imageSon, rythme }), divulgache, texte,
  });
}

export const EXEMPLES = Object.freeze([
  exemple('ex-01', 'sept-samourais', 'compte-demo-1', '2026-10-04T18:20:00Z', 10, [9, 10, 9, 8], false,
    'Trois heures et demie qui passent sans qu’on regarde l’heure. La première moitié prend le temps de recruter '
    + 'chaque samouraï, et c’est là que tout se joue : quand l’action arrive, on connaît chacun d’eux et on craint pour '
    + 'eux. La bataille sous la pluie reste une leçon de mise en scène, lisible malgré le chaos.'),
  exemple('ex-02', 'sept-samourais', 'compte-demo-3', '2026-10-19T09:05:00Z', 9, [9, 9, null, 7], false,
    'Un classique qui mérite sa réputation, même si la longue préparation pourra dérouter un public habitué au montage '
    + 'd’aujourd’hui. Ce que j’en retiens surtout, c’est le regard porté sur les paysans, ni idéalisés ni méprisés, et '
    + 'la mélancolie de ces guerriers qui sentent leur monde finir.'),
  exemple('ex-03', 'sept-samourais', 'compte-demo-5', '2026-11-27T21:40:00Z', 9, [8, 9, 10, 8], false,
    'Le noir et blanc est d’une richesse incroyable : la boue, la pluie et le vent dans les herbes donnent une matière '
    + 'presque physique à chaque plan. Le personnage le plus bruyant de la bande apporte une énergie comique bienvenue, '
    + 'et le film alterne sans heurt l’humour, l’attente et la tension.'),
  exemple('ex-04', 'parasite', 'compte-demo-2', '2026-10-08T20:15:00Z', 10, [10, 9, 9, 9], false,
    'Un film qui change de genre sans jamais perdre le fil. On rit beaucoup pendant la première heure, puis de moins en '
    + 'moins, et la mise en scène dit tout par l’espace : les escaliers, les fenêtres, ce qui est en haut et ce qui est '
    + 'en bas. Une satire sociale précise, servie par une distribution impeccable.'),
  exemple('ex-05', 'parasite', 'compte-demo-4', '2026-11-02T22:30:00Z', 8, [9, 8, 9, 6], true,
    'Je parle ici de la seconde moitié. La soirée de pluie qui fait basculer l’histoire est magistrale, mais j’ai '
    + 'trouvé l’escalade finale un peu appuyée, comme si le film voulait être sûr que son message soit compris. La '
    + 'découverte faite au milieu du récit reste l’un des retournements les mieux préparés que j’aie vus.'),
  exemple('ex-06', 'parasite', 'compte-demo-6', '2026-12-09T19:00:00Z', 9, [9, 9, null, 8], false,
    'Revu après plusieurs années, il tient parfaitement : chaque détail du début prend un autre sens au second '
    + 'visionnage. Le film ne choisit pas de héros, il observe deux familles qui se regardent sans se voir, et c’est '
    + 'ce refus de simplifier qui le rend si inconfortable et si fort.'),
  exemple('ex-07', 'voyage-a-tokyo', 'compte-demo-1', '2026-10-12T16:45:00Z', 9, [9, 10, 8, 6], false,
    'Rien d’extraordinaire ne s’y passe et pourtant tout y est. Les plans fixes, filmés à hauteur de tatami, laissent '
    + 'les visages faire le travail. Il faut accepter la lenteur, qui est le sujet même du film : le temps que les '
    + 'enfants n’ont plus pour leurs parents. J’en suis sorti longtemps silencieux.'),
  exemple('ex-08', 'voyage-a-tokyo', 'compte-demo-5', '2026-11-15T21:10:00Z', 7, [8, 9, 7, 4], false,
    'Je reconnais la finesse du regard et la justesse des acteurs, mais j’avoue avoir lutté contre le rythme pendant '
    + 'la première heure. Le film demande une disponibilité que je n’avais pas ce soir-là. Je le note sur ce qu’il fait '
    + 'de très beau, en sachant qu’un second visionnage changerait sans doute mon avis.'),
  exemple('ex-09', 'le-parrain', 'compte-demo-2', '2026-10-21T20:50:00Z', 10, [10, 10, 9, 8], false,
    'La longue scène du mariage installe tout un monde, ses règles, ses loyautés et ses menaces. La lumière très '
    + 'sombre, presque brune, donne au film l’allure d’un vieux tableau de famille. Une tragédie au sens fort, où chaque '
    + 'choix en entraîne un autre, portée par une musique qu’on n’oublie pas.'),
  exemple('ex-10', 'le-parrain', 'compte-demo-3', '2026-12-01T22:05:00Z', 8, [9, 10, 8, 6], false,
    'Immense par le jeu et l’écriture, un peu long dans sa partie centrale à mon goût. Le film a été tant cité, '
    + 'parodié et copié qu’il faut un effort pour le voir avec des yeux neufs, mais l’effort vaut la peine : la '
    + 'transformation progressive du personnage principal est d’une précision rare.'),
  exemple('ex-11', 'breaking-bad', 'compte-demo-4', '2026-10-15T23:00:00Z', 9, [10, 10, 8, 7], false,
    'La première saison avance lentement, le temps de poser les personnages, puis la série trouve une mécanique '
    + 'implacable. Ce qui impressionne, c’est la cohérence : chaque décision a des conséquences qui reviennent des '
    + 'épisodes plus tard. Les paysages du Nouveau-Mexique lui donnent une identité visuelle très forte.'),
  exemple('ex-12', 'breaking-bad', 'compte-demo-6', '2026-11-20T21:35:00Z', 10, [10, 10, 9, 9], true,
    'Je parle ici des dernières saisons. Le basculement du personnage principal, que la série annonce dès le début, '
    + 'est mené jusqu’au bout sans complaisance, et l’épisode où tout s’effondre est l’un des plus éprouvants que j’aie '
    + 'vus à la télévision. La conclusion referme l’histoire de façon nette, sans tricher.'),
  exemple('ex-13', 'breaking-bad', 'compte-demo-1', '2026-12-11T20:20:00Z', 7, [8, 9, 7, 5], false,
    'Très bien écrite et superbement jouée, mais j’ai eu du mal à rester attaché à des personnages aussi antipathiques '
    + 'sur la durée. Certaines intrigues secondaires m’ont paru étirées pour remplir les saisons. Je comprends '
    + 'l’enthousiasme général sans le partager tout à fait : une série que j’admire plus que je ne l’aime.'),
  exemple('ex-14', 'bureau-des-legendes', 'compte-demo-2', '2026-10-27T19:40:00Z', 9, [9, 9, 7, 8], false,
    'Une série d’espionnage qui préfère les bureaux, les réunions et les doutes aux fusillades, et qui y gagne en '
    + 'crédibilité. On comprend peu à peu le coût humain d’une double vie. Les saisons sont inégales, mais les '
    + 'meilleures sont d’une tension rare, avec des dialogues très précis.'),
  exemple('ex-15', 'bureau-des-legendes', 'compte-demo-5', '2026-12-04T22:15:00Z', 8, [8, 8, null, 7], false,
    'J’ai aimé le réalisme du quotidien du service, les procédures, les rapports entre agents et responsables. La '
    + 'série demande de l’attention, beaucoup de choses passent par des regards ou des silences. Quelques intrigues '
    + 's’étirent un peu, mais l’ensemble reste passionnant et ne tombe jamais dans le cliché.'),
  exemple('ex-16', 'dark', 'compte-demo-3', '2026-10-30T21:00:00Z', 9, [10, 8, 9, 7], false,
    'Un casse-tête construit avec un soin maniaque, où chaque détail compte. Il faut presque prendre des notes pour '
    + 'suivre les familles et les époques, mais la série récompense cette attention. La pluie, la musique grave et les '
    + 'forêts sombres créent une atmosphère unique. Le premier épisode est lent : accrochez-vous.'),
  exemple('ex-17', 'dark', 'compte-demo-4', '2026-11-24T20:45:00Z', 6, [7, 7, 8, 4], false,
    'Visuellement superbe et très ambitieuse, mais j’ai fini par me lasser des explications qui s’empilent. À partir '
    + 'd’un certain moment, j’avais l’impression de résoudre une grille plutôt que de m’attacher aux personnages. Les '
    + 'amateurs de récits complexes adoreront ; moi, j’ai décroché par moments.'),
  exemple('ex-18', 'dark', 'compte-demo-6', '2026-12-14T22:50:00Z', 9, [9, 8, 9, 8], true,
    'Je parle de la fin. J’avais peur que la série ne sache pas refermer toutes les boucles qu’elle avait ouvertes : '
    + 'elle y parvient, avec une idée finale cohérente avec tout ce qui précède et une dernière scène très émouvante. '
    + 'Revoir le premier épisode après coup est un vrai plaisir, tant les indices étaient déjà là.'),
  exemple('ex-19', 'in-the-mood-for-love', 'compte-demo-1', '2026-11-06T21:25:00Z', 10, [8, 10, 10, 7], false,
    'Un film qui tient presque entier dans des couloirs étroits, des escaliers et des ralentis, et qui rend palpable '
    + 'tout ce que les personnages ne disent pas. Les robes, la lumière et la musique répétée créent une sorte de '
    + 'rituel. C’est l’un des plus beaux films sur la retenue, sans une scène de trop.'),
  exemple('ex-20', 'in-the-mood-for-love', 'compte-demo-4', '2026-12-06T20:10:00Z', 8, [7, 9, 10, 6], false,
    'La beauté formelle est stupéfiante, chaque plan pourrait être une photographie. J’ai parfois trouvé que le style '
    + 'prenait le pas sur l’émotion, surtout avec les ralentis répétés, mais le dernier tiers m’a rattrapé. À voir de '
    + 'préférence sur un grand écran et sans distraction, pour se laisser porter.'),
  exemple('ex-21', 'voyage-de-chihiro', 'compte-demo-2', '2026-10-10T15:30:00Z', 10, [9, 9, 10, 9], false,
    'Une imagination qui ne s’épuise jamais : chaque pièce de l’établissement de bains invente une créature, une règle, '
    + 'un détail. Sous la fantaisie, c’est l’histoire d’une enfant qui apprend à travailler, à se faire confiance et à '
    + 'garder ce qui la fait elle-même. Il se regarde à tout âge.'),
  exemple('ex-22', 'voyage-de-chihiro', 'compte-demo-5', '2026-11-29T14:55:00Z', 9, [8, 8, 10, 8], false,
    'L’animation dessinée à la main atteint ici un niveau de détail impressionnant, des reflets sur l’eau aux '
    + 'mouvements des esprits. Le récit suit parfois une logique de rêve qui ne s’explique pas, ce qui peut dérouter, '
    + 'mais c’est justement ce qui le rend si singulier et si attachant, même pour un adulte.'),
  exemple('ex-23', 'bataille-d-alger', 'compte-demo-3', '2026-11-01T18:00:00Z', 10, [9, 9, 9, 9], false,
    'Tourné quelques années à peine après les faits, dans les rues mêmes de la casbah, le film a une force documentaire '
    + 'saisissante. Il montre la mécanique de la violence des deux côtés sans détourner le regard, ce qui le rend '
    + 'toujours aussi dérangeant. La musique accompagne le récit avec une gravité qui ne force jamais l’émotion.'),
  exemple('ex-24', 'bataille-d-alger', 'compte-demo-6', '2026-12-02T19:20:00Z', 9, [9, 8, 9, 8], false,
    'Ce qui frappe, c’est le refus du spectaculaire : pas de héros de cinéma, des visages, des foules, des gestes '
    + 'précis. Le film montre comment s’organise une résistance clandestine et comment une armée cherche à la briser, '
    + 'avec une froideur presque clinique. Indispensable pour comprendre cette période.'),
  exemple('ex-25', 'chronique-des-annees-de-braise', 'compte-demo-2', '2026-11-11T17:35:00Z', 10, [9, 9, 10, null],
    false,
    'Une fresque ample qui prend le temps de montrer la terre, la sécheresse, le travail et l’humiliation avant de '
    + 'raconter la révolte. Les paysages sont filmés avec une grandeur rare, et le film relie l’histoire d’un homme à '
    + 'celle de tout un pays. Long, certes, mais d’une puissance qui justifie sa place dans l’histoire du cinéma.'),
  exemple('ex-26', 'mad-max-fury-road', 'compte-demo-3', '2026-10-24T22:40:00Z', 9, [6, 8, 10, 10], false,
    'Deux heures de poursuite presque continue, et pourtant on ne s’y perd jamais : la géographie de chaque scène est '
    + 'claire, les enjeux aussi. Le scénario tient en quelques lignes, mais les personnages existent par leurs gestes '
    + 'plus que par leurs dialogues. Les cascades, les couleurs saturées et le montage forment un vrai spectacle.'),
  exemple('ex-27', 'mad-max-fury-road', 'compte-demo-5', '2026-12-08T23:15:00Z', 6, [4, 7, 9, 7], false,
    'Techniquement impressionnant, je ne le conteste pas, mais l’histoire est trop mince pour me tenir en haleine sur '
    + 'toute la durée. Au bout d’une heure, les poursuites se ressemblent et j’attendais autre chose que de nouveaux '
    + 'véhicules. Les amateurs d’action pure y trouveront leur compte ; moi, j’étais saturé avant la fin.'),
  exemple('ex-28', 'get-out', 'compte-demo-4', '2026-10-31T21:50:00Z', 8, [9, 9, 7, 8], false,
    'Un film d’horreur qui fonctionne d’abord comme une comédie de malaise : chaque conversation polie sonne faux, et '
    + 'on rit jaune. La tension monte très progressivement, jusqu’à une dernière partie plus classique dans le genre, '
    + 'mais efficace. Un premier film d’une grande maîtrise, qui a beaucoup à dire sans faire la leçon.'),
  exemple('ex-29', 'amelie-poulain', 'compte-demo-6', '2026-11-08T16:05:00Z', 9, [8, 9, 10, 8], false,
    'Une carte postale assumée de Paris, avec ses verts et ses rouges, ses objets et ses petites manies. Le film '
    + 'multiplie les trouvailles visuelles et les portraits express, avec une tendresse contagieuse. On peut le trouver '
    + 'trop sucré, mais j’aime sa façon de célébrer les détails minuscules de la vie quotidienne.'),
  exemple('ex-30', 'amelie-poulain', 'compte-demo-3', '2026-12-12T18:30:00Z', 5, [5, 7, 8, 5], false,
    'Je reconnais l’inventivité de la mise en scène, mais ce Paris propre et sans aspérités m’a laissé à distance. '
    + 'L’accumulation de trouvailles finit par fatiguer, et le personnage principal m’a paru plus décoratif '
    + 'qu’attachant. Un film agréable à regarder, dont il ne me restait pas grand-chose quelques jours plus tard.'),
  exemple('ex-31', 'fleabag', 'compte-demo-1', '2026-11-18T22:00:00Z', 10, [10, 10, 7, 10], false,
    'Douze épisodes courts, sans une minute perdue. Les regards caméra, d’abord drôles, deviennent un procédé '
    + 'bouleversant au fil de la deuxième saison. L’écriture est d’une précision redoutable : une phrase suffit à faire '
    + 'rire puis à serrer la gorge. Une des rares séries qui savent s’arrêter au sommet de leur forme.'),
  exemple('ex-32', 'chernobyl', 'compte-demo-4', '2026-11-13T20:30:00Z', 9, [9, 9, 10, 8], false,
    'La reconstitution est d’une minutie qui donne le vertige, des intérieurs soviétiques aux gestes des techniciens. '
    + 'La série explique des phénomènes complexes sans jamais perdre le spectateur, et montre le prix du mensonge '
    + 'institutionnel. Certains raccourcis historiques se discutent, mais l’ensemble reste d’une force rare.'),
  exemple('ex-33', 'rashomon', 'compte-demo-5', '2026-10-17T17:10:00Z', 8, [9, 8, 8, 7], false,
    'Le principe des versions contradictoires est devenu si célèbre qu’on oublie à quel point le film est aussi une '
    + 'affaire de lumière, de forêt et de visages. Les récits successifs s’enchaînent sans lourdeur, et la question de '
    + 'la vérité reste ouverte. Un film court et dense, qui supporte très bien plusieurs visionnages.'),
]);
