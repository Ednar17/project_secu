// Critiques d'EXEMPLE, écrites pour la démonstration : elles montrent le site, elles ne disent rien de l'avis
// d'un public réel. Chacune porte `exemple: true` et est signée par un compte fictif évident (compte-demo-1 à
// compte-demo-6) ; la page les marque « exemple de démonstration ». Les textes qui révèlent l'intrigue restent
// vagues et sont marqués `divulgache: true` (masqués par défaut). Le pour et le contre de chacune sont tirés de son
// propre texte ; null quand il n'en dit rien.

// `saison` : pour une série, la dernière saison que l'auteur dit avoir vue.
function exemple(id, oeuvre, auteur, date, note, criteres, divulgache, [pour, contre], texte, saison = null) {
  const [scenario, interpretation, imageSon, rythme] = criteres;
  return Object.freeze({
    id, oeuvre, auteur, exemple: true, date, modifieeLe: null, saison, note,
    criteres: Object.freeze({ scenario, interpretation, imageSon, rythme }), pour, contre, divulgache, texte,
  });
}

export const EXEMPLES = Object.freeze([
  exemple('ex-01', 'sept-samourais', 'compte-demo-1', '2026-10-04T18:20:00Z', 10, [9, 10, 9, 8], false,
    ['Une bataille sous la pluie, lisible malgré le chaos', null],
    'Trois heures et demie qui passent sans qu’on regarde l’heure. La première moitié prend le temps de recruter '
    + 'chaque samouraï, et c’est là que tout se joue : quand l’action arrive, on connaît chacun d’eux et on craint pour '
    + 'eux. La bataille sous la pluie reste une leçon de mise en scène, lisible malgré le chaos.'),
  exemple('ex-02', 'sept-samourais', 'compte-demo-3', '2026-10-19T09:05:00Z', 9, [9, 9, null, 7], false,
    ['Un regard sur les paysans ni idéalisé ni méprisant', 'Une longue préparation qui peut dérouter'],
    'Un classique qui mérite sa réputation, même si la longue préparation pourra dérouter un public habitué au montage '
    + 'd’aujourd’hui. Ce que j’en retiens surtout, c’est le regard porté sur les paysans, ni idéalisés ni méprisés, et '
    + 'la mélancolie de ces guerriers qui sentent leur monde finir.'),
  exemple('ex-03', 'sept-samourais', 'compte-demo-5', '2026-11-27T21:40:00Z', 9, [8, 9, 10, 8], false,
    ['Un noir et blanc presque physique : la boue, la pluie, le vent', null],
    'Le noir et blanc est d’une richesse incroyable : la boue, la pluie et le vent dans les herbes donnent une matière '
    + 'presque physique à chaque plan. Le personnage le plus bruyant de la bande apporte une énergie comique bienvenue, '
    + 'et le film alterne sans heurt l’humour, l’attente et la tension.'),
  exemple('ex-37', 'sept-samourais', 'compte-demo-2', '2026-10-07T20:05:00Z', 8, [8, 9, 8, 6], false,
    ['Chaque samouraï a son caractère bien à lui', 'La durée demande une vraie soirée libre'],
    'On distingue très vite les sept hommes, chacun avec sa façon de marcher, de parler et de se battre, et c’est un '
    + 'beau travail d’écriture. La durée demande une vraie soirée libre, et je conseille de ne pas le commencer '
    + 'fatigué. Une fois dedans, on reste.'),
  exemple('ex-38', 'sept-samourais', 'compte-demo-4', '2026-11-08T17:25:00Z', 7, [7, 8, 8, 5], false,
    ['Des combats filmés avec une clarté étonnante', null],
    'Je comprends sa réputation : les combats sont filmés avec une clarté étonnante et la troupe est attachante. J’ai '
    + 'trouvé des passages au village qui traînent, surtout au milieu, et un jeu parfois très appuyé pour mon goût. Un '
    + 'grand film que j’estime sans l’adorer.'),
  exemple('ex-04', 'parasite', 'compte-demo-2', '2026-10-08T20:15:00Z', 10, [10, 9, 9, 9], false,
    ['Une mise en scène qui dit tout par l’espace', null],
    'Un film qui change de genre sans jamais perdre le fil. On rit beaucoup pendant la première heure, puis de moins en '
    + 'moins, et la mise en scène dit tout par l’espace : les escaliers, les fenêtres, ce qui est en haut et ce qui est '
    + 'en bas. Une satire sociale précise, servie par une distribution impeccable.'),
  exemple('ex-05', 'parasite', 'compte-demo-4', '2026-11-02T22:30:00Z', 8, [9, 8, 9, 6], true,
    ['Une soirée de pluie magistrale', 'Une escalade finale un peu appuyée'],
    'Je parle ici de la seconde moitié. La soirée de pluie qui fait basculer l’histoire est magistrale, mais j’ai '
    + 'trouvé l’escalade finale un peu appuyée, comme si le film voulait être sûr que son message soit compris. La '
    + 'découverte faite au milieu du récit reste l’un des retournements les mieux préparés que j’aie vus.'),
  exemple('ex-06', 'parasite', 'compte-demo-6', '2026-12-09T19:00:00Z', 9, [9, 9, null, 8], false,
    ['Chaque détail du début prend un autre sens au second visionnage', null],
    'Revu après plusieurs années, il tient parfaitement : chaque détail du début prend un autre sens au second '
    + 'visionnage. Le film ne choisit pas de héros, il observe deux familles qui se regardent sans se voir, et c’est '
    + 'ce refus de simplifier qui le rend si inconfortable et si fort.'),
  exemple('ex-39', 'parasite', 'compte-demo-1', '2026-10-18T21:05:00Z', 9, [9, 10, 8, 9], false,
    ['Des acteurs qui passent du rire à l’inquiétude', null],
    'La troupe est formidable : les acteurs passent du rire à l’inquiétude dans la même réplique, sans que cela '
    + 'paraisse forcé. La maison est presque un personnage à elle seule, avec ses recoins et ses grandes vitres. Je '
    + 'n’ai pas regardé ma montre une seule fois.'),
  exemple('ex-40', 'parasite', 'compte-demo-3', '2026-11-12T19:30:00Z', 7, [8, 9, 8, 7], false,
    ['Un humour noir très bien dosé', 'Des personnages réduits à leur rôle social'],
    'L’humour noir est très bien dosé et la première partie se savoure comme une comédie d’arnaque. J’ai eu plus de '
    + 'réserves ensuite : certains personnages me semblent réduits à leur rôle social, au service d’une démonstration. '
    + 'C’est brillant, mais un peu calculé.'),
  exemple('ex-41', 'parasite', 'compte-demo-5', '2026-12-03T22:10:00Z', 8, [9, 9, 9, 7], false,
    ['Une maison filmée comme un labyrinthe', 'Un changement de ton brutal au milieu'],
    'La maison est filmée comme un labyrinthe dont on croit connaître chaque pièce, et la mise en scène en joue avec '
    + 'beaucoup d’adresse. Le changement de ton au milieu est brutal et m’a sorti du film quelques minutes. Il m’a vite '
    + 'repris, et j’y repense souvent.'),
  exemple('ex-07', 'voyage-a-tokyo', 'compte-demo-1', '2026-10-12T16:45:00Z', 9, [9, 10, 8, 6], false,
    ['Des plans fixes qui laissent les visages faire le travail', 'Une lenteur qu’il faut accepter'],
    'Rien d’extraordinaire ne s’y passe et pourtant tout y est. Les plans fixes, filmés à hauteur de tatami, laissent '
    + 'les visages faire le travail. Il faut accepter la lenteur, qui est le sujet même du film : le temps que les '
    + 'enfants n’ont plus pour leurs parents. J’en suis sorti longtemps silencieux.'),
  exemple('ex-08', 'voyage-a-tokyo', 'compte-demo-5', '2026-11-15T21:10:00Z', 7, [8, 9, 7, 4], false,
    ['La justesse des acteurs, la finesse du regard', 'Un rythme contre lequel j’ai lutté pendant une heure'],
    'Je reconnais la finesse du regard et la justesse des acteurs, mais j’avoue avoir lutté contre le rythme pendant '
    + 'la première heure. Le film demande une disponibilité que je n’avais pas ce soir-là. Je le note sur ce qu’il fait '
    + 'de très beau, en sachant qu’un second visionnage changerait sans doute mon avis.'),
  exemple('ex-42', 'voyage-a-tokyo', 'compte-demo-2', '2026-10-22T18:10:00Z', 10, [10, 10, 9, 8], false,
    ['Une douceur qui rend le propos encore plus cruel', null],
    'Personne ne crie, personne n’est vraiment méchant, et voilà ce qui fait mal. Cette douceur rend le propos encore '
    + 'plus cruel : des enfants débordés, des parents qui n’osent pas déranger. Je l’ai trouvé d’une justesse totale, '
    + 'et j’ai appelé les miens le soir même.'),
  exemple('ex-43', 'voyage-a-tokyo', 'compte-demo-3', '2026-11-03T20:40:00Z', 8, [9, 9, 8, 5], false,
    ['Des acteurs d’une retenue bouleversante', 'Il ne se passe presque rien pendant de longs moments'],
    'Les acteurs sont d’une retenue bouleversante, surtout dans les sourires polis qui cachent la déception. Il ne se '
    + 'passe presque rien pendant de longs moments, et il faut l’accepter avant de s’asseoir. J’y ai trouvé une émotion '
    + 'qui arrive tard et qui reste.'),
  exemple('ex-44', 'voyage-a-tokyo', 'compte-demo-6', '2026-11-24T17:50:00Z', 6, [7, 8, 7, 3], false,
    ['Une observation très juste de la famille', 'Une lenteur qui m’a souvent perdu'],
    'L’observation de la famille est très juste, et plusieurs petites phrases sonnent comme des choses entendues chez '
    + 'soi. Cette lenteur m’a souvent perdu, avec des conversations qui répètent les mêmes politesses. Je vois la '
    + 'finesse, je n’ai pas été emporté.'),
  exemple('ex-09', 'le-parrain', 'compte-demo-2', '2026-10-21T20:50:00Z', 10, [10, 10, 9, 8], false,
    ['Une tragédie où chaque choix en entraîne un autre', null],
    'La longue scène du mariage installe tout un monde, ses règles, ses loyautés et ses menaces. La lumière très '
    + 'sombre, presque brune, donne au film l’allure d’un vieux tableau de famille. Une tragédie au sens fort, où chaque '
    + 'choix en entraîne un autre, portée par une musique qu’on n’oublie pas.'),
  exemple('ex-10', 'le-parrain', 'compte-demo-3', '2026-12-01T22:05:00Z', 8, [9, 10, 8, 6], false,
    ['La transformation du personnage principal, d’une précision rare', 'Une partie centrale un peu longue'],
    'Immense par le jeu et l’écriture, un peu long dans sa partie centrale à mon goût. Le film a été tant cité, '
    + 'parodié et copié qu’il faut un effort pour le voir avec des yeux neufs, mais l’effort vaut la peine : la '
    + 'transformation progressive du personnage principal est d’une précision rare.'),
  exemple('ex-45', 'le-parrain', 'compte-demo-1', '2026-10-05T21:30:00Z', 9, [9, 10, 10, 8], false,
    ['Une lumière sombre qui fait tout un monde', null],
    'La lumière sombre fait tout un monde à elle seule : des bureaux fermés, des visages à moitié dans l’ombre, et '
    + 'dehors des fêtes en plein soleil. Les acteurs parlent bas et l’on tend l’oreille. Trois heures pendant '
    + 'lesquelles je n’ai pas décroché une minute.'),
  exemple('ex-46', 'le-parrain', 'compte-demo-5', '2026-11-09T22:15:00Z', 10, [10, 10, 9, 9], false,
    ['Des acteurs qui imposent le silence', 'Des femmes laissées à l’arrière-plan'],
    'Les acteurs imposent le silence dès qu’ils entrent dans une pièce, et chaque dîner de famille ressemble à une '
    + 'négociation. On peut regretter des femmes laissées à l’arrière-plan, qui subissent plus qu’elles n’agissent. '
    + 'Pour le reste, je le trouve sans défaut.'),
  exemple('ex-47', 'le-parrain', 'compte-demo-6', '2026-11-23T20:00:00Z', 6, [8, 9, 8, 4], false,
    ['Une musique qui reste en tête', 'Un rythme pesant et beaucoup de noms à retenir'],
    'La musique reste en tête et plusieurs scènes sont tenues avec une grande maîtrise. J’ai peiné avec le rythme '
    + 'pesant et le nombre de noms à retenir, au point de confondre des seconds rôles. Je reconnais l’importance du '
    + 'film plus que je n’ai pris de plaisir.'),
  exemple('ex-11', 'breaking-bad', 'compte-demo-4', '2026-10-15T23:00:00Z', 9, [10, 10, 8, 7], false,
    ['Chaque décision a des conséquences, des épisodes plus tard', 'Une première saison qui avance lentement'],
    'La première saison avance lentement, le temps de poser les personnages, puis la série trouve une mécanique '
    + 'implacable. Ce qui impressionne, c’est la cohérence : chaque décision a des conséquences qui reviennent des '
    + 'épisodes plus tard. Les paysages du Nouveau-Mexique lui donnent une identité visuelle très forte.', 5),
  exemple('ex-12', 'breaking-bad', 'compte-demo-6', '2026-11-20T21:35:00Z', 10, [10, 10, 9, 9], true,
    ['Une conclusion nette, qui ne triche pas', null],
    'Je parle ici des dernières saisons. Le basculement du personnage principal, que la série annonce dès le début, '
    + 'est mené jusqu’au bout sans complaisance, et l’épisode où tout s’effondre est l’un des plus éprouvants que j’aie '
    + 'vus à la télévision. La conclusion referme l’histoire de façon nette, sans tricher.', 5),
  exemple('ex-13', 'breaking-bad', 'compte-demo-1', '2026-12-11T20:20:00Z', 7, [8, 9, 7, 5], false,
    ['Très bien écrite et superbement jouée', 'Des personnages antipathiques, des intrigues secondaires étirées'],
    'Très bien écrite et superbement jouée, mais j’ai eu du mal à rester attaché à des personnages aussi antipathiques '
    + 'sur la durée. Certaines intrigues secondaires m’ont paru étirées pour remplir les saisons. Je comprends '
    + 'l’enthousiasme général sans le partager tout à fait : une série que j’admire plus que je ne l’aime.', 3),
  exemple('ex-48', 'breaking-bad', 'compte-demo-2', '2026-10-29T21:45:00Z', 10, [10, 10, 9, 8], false,
    ['Un personnage principal qui change sous nos yeux', null],
    'Peu de séries montrent un tel changement sans tricher : le personnage principal change sous nos yeux, par '
    + 'petites décisions que l’on comprend une à une. Les seconds rôles sont aussi soignés que lui. J’ai enchaîné les '
    + 'épisodes bien plus tard que prévu.', 5),
  exemple('ex-49', 'breaking-bad', 'compte-demo-3', '2026-11-14T22:05:00Z', 8, [9, 10, 8, 6], false,
    ['Une interprétation impressionnante sur toute la durée', 'Des épisodes qui font du surplace'],
    'L’interprétation est impressionnante sur toute la durée, et le duo central fonctionne à merveille, '
    + 'entre agacement et attachement. Quelques épisodes font du surplace et auraient pu être resserrés. L’ensemble '
    + 'reste l’une des séries les mieux tenues que j’aie vues.', 5),
  exemple('ex-50', 'breaking-bad', 'compte-demo-5', '2026-11-28T21:00:00Z', 8, [9, 9, 9, 7], false,
    ['Des idées de mise en scène à chaque épisode', 'Une violence parfois éprouvante'],
    'Il y a des idées de mise en scène à chaque épisode : des angles inattendus, des ouvertures énigmatiques, un '
    + 'désert filmé comme dans un western. La violence est parfois éprouvante et j’ai dû faire des pauses. Je n’en suis '
    + 'qu’au milieu de la série et je continue.', 3),
  exemple('ex-14', 'bureau-des-legendes', 'compte-demo-2', '2026-10-27T19:40:00Z', 9, [9, 9, 7, 8], false,
    ['Une tension rare, sans fusillades', 'Des saisons inégales'],
    'Une série d’espionnage qui préfère les bureaux, les réunions et les doutes aux fusillades, et qui y gagne en '
    + 'crédibilité. On comprend peu à peu le coût humain d’une double vie. Les saisons sont inégales, mais les '
    + 'meilleures sont d’une tension rare, avec des dialogues très précis.', 5),
  exemple('ex-15', 'bureau-des-legendes', 'compte-demo-5', '2026-12-04T22:15:00Z', 8, [8, 8, null, 7], false,
    ['Le réalisme du quotidien du service', 'Quelques intrigues qui s’étirent'],
    'J’ai aimé le réalisme du quotidien du service, les procédures, les rapports entre agents et responsables. La '
    + 'série demande de l’attention, beaucoup de choses passent par des regards ou des silences. Quelques intrigues '
    + 's’étirent un peu, mais l’ensemble reste passionnant et ne tombe jamais dans le cliché.', 4),
  exemple('ex-51', 'bureau-des-legendes', 'compte-demo-1', '2026-10-13T20:25:00Z', 8, [9, 9, 7, 7], false,
    ['Des personnages adultes et crédibles', 'Une image assez terne'],
    'Les personnages sont adultes et crédibles, avec leurs fatigues, leurs petites lâchetés et leur humour de bureau. '
    + 'L’image est assez terne et ne cherche jamais à séduire. C’est l’écriture qui tient tout, et elle tient très bien '
    + 'd’une saison à l’autre.', 3),
  exemple('ex-52', 'bureau-des-legendes', 'compte-demo-4', '2026-11-07T21:55:00Z', 7, [7, 9, 6, 6], false,
    ['Des acteurs d’une sobriété remarquable', 'Une histoire sentimentale moins convaincante que le reste'],
    'Les acteurs sont d’une sobriété remarquable et les réunions les plus banales deviennent tendues. L’histoire '
    + 'sentimentale m’a paru moins convaincante que le reste, et elle prend de la place. Quand la série reste sur le '
    + 'métier, je la trouve excellente.', 2),
  exemple('ex-53', 'bureau-des-legendes', 'compte-demo-6', '2026-11-27T22:30:00Z', 10, [10, 9, 8, 9], false,
    ['Une tension qui naît d’une simple conversation', null],
    'La tension naît d’une simple conversation, d’un détail qui ne colle pas, d’un silence trop long au téléphone. '
    + 'J’ai rarement vu une série faire autant confiance à l’attention du public. Les cinq saisons forment un ensemble '
    + 'que je recommande sans hésiter.', 5),
  exemple('ex-16', 'dark', 'compte-demo-3', '2026-10-30T21:00:00Z', 9, [10, 8, 9, 7], false,
    ['Un casse-tête construit avec un soin maniaque', 'Un premier épisode lent'],
    'Un casse-tête construit avec un soin maniaque, où chaque détail compte. Il faut presque prendre des notes pour '
    + 'suivre les familles et les époques, mais la série récompense cette attention. La pluie, la musique grave et les '
    + 'forêts sombres créent une atmosphère unique. Le premier épisode est lent : accrochez-vous.', 3),
  exemple('ex-17', 'dark', 'compte-demo-4', '2026-11-24T20:45:00Z', 6, [7, 7, 8, 4], false,
    ['Visuellement superbe, très ambitieuse', 'Des explications qui s’empilent, aux dépens des personnages'],
    'Visuellement superbe et très ambitieuse, mais j’ai fini par me lasser des explications qui s’empilent. À partir '
    + 'd’un certain moment, j’avais l’impression de résoudre une grille plutôt que de m’attacher aux personnages. Les '
    + 'amateurs de récits complexes adoreront ; moi, j’ai décroché par moments.', 2),
  exemple('ex-18', 'dark', 'compte-demo-6', '2026-12-14T22:50:00Z', 9, [9, 8, 9, 8], true,
    ['Toutes les boucles ouvertes finissent par se refermer', null],
    'Je parle de la fin. J’avais peur que la série ne sache pas refermer toutes les boucles qu’elle avait ouvertes : '
    + 'elle y parvient, avec une idée finale cohérente avec tout ce qui précède et une dernière scène très émouvante. '
    + 'Revoir le premier épisode après coup est un vrai plaisir, tant les indices étaient déjà là.', 3),
  exemple('ex-54', 'dark', 'compte-demo-1', '2026-10-20T21:20:00Z', 8, [9, 8, 9, 6], false,
    ['Une atmosphère pesante très réussie', 'Des liens de famille difficiles à suivre'],
    'L’atmosphère pesante est très réussie, entre la forêt, la centrale et cette pluie qui ne s’arrête pas. Les liens '
    + 'de famille sont difficiles à suivre et j’ai dessiné un arbre sur un coin de feuille. Le jeu en vaut la peine si '
    + 'l’on aime chercher.', 2),
  exemple('ex-55', 'dark', 'compte-demo-2', '2026-11-10T22:35:00Z', 7, [8, 7, 9, 5], false,
    ['Une musique et des images qui envoûtent', 'Des personnages tristes et peu incarnés'],
    'La musique et les images envoûtent dès les premières minutes, et le choix des acteurs d’une époque à l’autre est '
    + 'troublant de ressemblance. Les personnages restent tristes et peu incarnés à mon goût, tous sur le même ton. Une '
    + 'belle mécanique un peu froide.', 2),
  exemple('ex-56', 'dark', 'compte-demo-5', '2026-12-05T21:10:00Z', 9, [10, 8, 9, 8], false,
    ['Une construction d’une cohérence remarquable', 'Impossible à regarder d’un œil distrait'],
    'La construction est d’une cohérence remarquable, et chaque réponse ouvre une question mieux posée que la '
    + 'précédente. Impossible de la regarder d’un œil distrait : une pause sur le téléphone et l’on est perdu. J’ai '
    + 'adoré être obligé de me concentrer.', 3),
  exemple('ex-19', 'in-the-mood-for-love', 'compte-demo-1', '2026-11-06T21:25:00Z', 10, [8, 10, 10, 7], false,
    ['Ce que les personnages ne disent pas devient palpable', null],
    'Un film qui tient presque entier dans des couloirs étroits, des escaliers et des ralentis, et qui rend palpable '
    + 'tout ce que les personnages ne disent pas. Les robes, la lumière et la musique répétée créent une sorte de '
    + 'rituel. C’est l’un des plus beaux films sur la retenue, sans une scène de trop.'),
  exemple('ex-20', 'in-the-mood-for-love', 'compte-demo-4', '2026-12-06T20:10:00Z', 8, [7, 9, 10, 6], false,
    ['Chaque plan pourrait être une photographie', 'Un style qui prend parfois le pas sur l’émotion'],
    'La beauté formelle est stupéfiante, chaque plan pourrait être une photographie. J’ai parfois trouvé que le style '
    + 'prenait le pas sur l’émotion, surtout avec les ralentis répétés, mais le dernier tiers m’a rattrapé. À voir de '
    + 'préférence sur un grand écran et sans distraction, pour se laisser porter.'),
  exemple('ex-57', 'in-the-mood-for-love', 'compte-demo-2', '2026-10-16T21:00:00Z', 9, [8, 10, 10, 7], false,
    ['Une musique qui accompagne les gestes les plus simples', null],
    'Une femme descend chercher des nouilles, un homme fume sous une lampe, et la musique accompagne ces gestes '
    + 'simples jusqu’à les rendre inoubliables. Les deux acteurs disent énormément avec très peu. Je l’ai vu deux fois '
    + 'dans la semaine.'),
  exemple('ex-58', 'in-the-mood-for-love', 'compte-demo-3', '2026-11-19T20:45:00Z', 7, [6, 9, 10, 4], false,
    ['Des couleurs et des costumes magnifiques', 'Une intrigue très mince'],
    'Les couleurs et les costumes sont magnifiques, et les couloirs étroits donnent au film une intimité rare. '
    + 'L’intrigue est très mince et les scènes se ressemblent volontairement, ce qui m’a parfois lassé. Beau à '
    + 'regarder, plus difficile à suivre avec passion.'),
  exemple('ex-59', 'in-the-mood-for-love', 'compte-demo-6', '2026-12-01T22:00:00Z', 9, [9, 10, 9, 7], false,
    ['Une retenue des acteurs qui serre le cœur', 'Il faut aimer les répétitions et les ralentis'],
    'La retenue des acteurs serre le cœur : un regard évité, une main retirée, et tout est dit. Il faut aimer les '
    + 'répétitions et les ralentis, qui peuvent sembler précieux. Moi, je me suis laissé prendre par ce rythme de valse '
    + 'lente.'),
  exemple('ex-21', 'voyage-de-chihiro', 'compte-demo-2', '2026-10-10T15:30:00Z', 10, [9, 9, 10, 9], false,
    ['Une imagination qui ne s’épuise jamais', null],
    'Une imagination qui ne s’épuise jamais : chaque pièce de l’établissement de bains invente une créature, une règle, '
    + 'un détail. Sous la fantaisie, c’est l’histoire d’une enfant qui apprend à travailler, à se faire confiance et à '
    + 'garder ce qui la fait elle-même. Il se regarde à tout âge.'),
  exemple('ex-22', 'voyage-de-chihiro', 'compte-demo-5', '2026-11-29T14:55:00Z', 9, [8, 8, 10, 8], false,
    ['Un dessin à la main d’un niveau de détail impressionnant', 'Une logique de rêve qui peut dérouter'],
    'L’animation dessinée à la main atteint ici un niveau de détail impressionnant, des reflets sur l’eau aux '
    + 'mouvements des esprits. Le récit suit parfois une logique de rêve qui ne s’explique pas, ce qui peut dérouter, '
    + 'mais c’est justement ce qui le rend si singulier et si attachant, même pour un adulte.'),
  exemple('ex-60', 'voyage-de-chihiro', 'compte-demo-1', '2026-10-25T14:20:00Z', 9, [9, 9, 10, 8], false,
    ['Une héroïne qui grandit sans devenir parfaite', null],
    'La petite fille commence boudeuse et apeurée, puis apprend à dire merci, à travailler et à tenir parole. Elle '
    + 'grandit sans devenir parfaite, et voilà ce qui la rend proche. Autour d’elle, chaque créature mériterait son '
    + 'propre film.'),
  exemple('ex-61', 'voyage-de-chihiro', 'compte-demo-3', '2026-11-17T16:35:00Z', 10, [9, 9, 10, 9], false,
    ['Une musique d’une grande délicatesse', 'Quelques images peuvent effrayer les plus petits'],
    'La musique est d’une grande délicatesse et laisse respirer les moments calmes, comme ce trajet en train '
    + 'au-dessus de l’eau. Quelques images peuvent effrayer les plus petits, il vaut mieux regarder avec eux. Pour moi, '
    + 'c’est une merveille de bout en bout.'),
  exemple('ex-62', 'voyage-de-chihiro', 'compte-demo-4', '2026-12-04T15:10:00Z', 7, [6, 8, 10, 6], false,
    ['Des décors foisonnants à regarder image par image', 'Un récit qui part dans tous les sens'],
    'Les décors foisonnent au point que l’on voudrait arrêter l’image pour tout regarder. Le récit part dans tous les '
    + 'sens au fil du voyage, avec de nouvelles règles qui arrivent sans prévenir. Un beau voyage, un peu '
    + 'désordonné à mon goût.'),
  exemple('ex-23', 'bataille-d-alger', 'compte-demo-3', '2026-11-01T18:00:00Z', 10, [9, 9, 9, 9], false,
    ['Une force documentaire saisissante, dans les rues mêmes de la casbah', null],
    'Tourné quelques années à peine après les faits, dans les rues mêmes de la casbah, le film a une force documentaire '
    + 'saisissante. Il montre la mécanique de la violence des deux côtés sans détourner le regard, ce qui le rend '
    + 'toujours aussi dérangeant. La musique accompagne le récit avec une gravité qui ne force jamais l’émotion.'),
  exemple('ex-24', 'bataille-d-alger', 'compte-demo-6', '2026-12-02T19:20:00Z', 9, [9, 8, 9, 8], false,
    ['Le refus du spectaculaire', null],
    'Ce qui frappe, c’est le refus du spectaculaire : pas de héros de cinéma, des visages, des foules, des gestes '
    + 'précis. Le film montre comment s’organise une résistance clandestine et comment une armée cherche à la briser, '
    + 'avec une froideur presque clinique. Indispensable pour comprendre cette période.'),
  exemple('ex-63', 'bataille-d-alger', 'compte-demo-1', '2026-10-09T19:40:00Z', 9, [9, 9, 9, 8], false,
    ['Des visages de foule inoubliables', null],
    'Les visages de la foule sont inoubliables, et l’on a sans cesse l’impression de regarder des images prises sur '
    + 'le vif. Le noir et blanc granuleux y est pour beaucoup. Un film qui pousse à ouvrir des livres d’histoire en '
    + 'rentrant chez soi.'),
  exemple('ex-64', 'bataille-d-alger', 'compte-demo-4', '2026-11-04T21:05:00Z', 8, [8, 8, 9, 8], false,
    ['Une tension qui ne retombe jamais', 'Des personnages que l’on connaît peu'],
    'La tension ne retombe jamais, portée par un montage sec et des percussions qui accélèrent le pouls. On connaît '
    + 'peu les personnages, qui sont surtout les rouages d’une lutte collective. C’est un parti pris fort, qui m’a '
    + 'parfois tenu à distance.'),
  exemple('ex-65', 'bataille-d-alger', 'compte-demo-5', '2026-11-29T18:25:00Z', 10, [9, 9, 10, 9], false,
    ['Une mise en scène au plus près des rues', 'Des scènes très dures à regarder'],
    'La mise en scène se tient au plus près des rues, des escaliers et des terrasses, et la ville devient le centre '
    + 'du récit. Certaines scènes sont très dures à regarder, et le film ne les adoucit pas. Je le tiens pour une œuvre '
    + 'majeure.'),
  exemple('ex-25', 'chronique-des-annees-de-braise', 'compte-demo-2', '2026-11-11T17:35:00Z', 10, [9, 9, 10, null],
    false,
    ['Des paysages filmés avec une grandeur rare', 'Long, même si sa puissance le justifie'],
    'Une fresque ample qui prend le temps de montrer la terre, la sécheresse, le travail et l’humiliation avant de '
    + 'raconter la révolte. Les paysages sont filmés avec une grandeur rare, et le film relie l’histoire d’un homme à '
    + 'celle de tout un pays. Long, certes, mais d’une puissance qui justifie sa place dans l’histoire du cinéma.'),
  exemple('ex-66', 'chronique-des-annees-de-braise', 'compte-demo-1', '2026-10-06T18:45:00Z', 9, [9, 9, 10, 7], false,
    ['Une ampleur visuelle impressionnante', 'Un début qui avance très lentement'],
    'L’ampleur visuelle impressionne, avec ces horizons nus, ces foules et ce vent qui ne lâche personne. Le début '
    + 'avance très lentement, le temps d’installer la misère et l’attente. La suite gagne en force et justifie '
    + 'largement cette patience.'),
  exemple('ex-67', 'chronique-des-annees-de-braise', 'compte-demo-3', '2026-10-28T20:30:00Z', 8, [8, 8, 10, 6], false,
    ['Des paysages qui racontent à eux seuls la sécheresse', 'Des dialogues parfois solennels'],
    'Les paysages racontent à eux seuls la sécheresse et l’exil, sans qu’il soit besoin d’explications. Les dialogues '
    + 'sont parfois solennels et certains personnages parlent comme des symboles. Cela reste une fresque généreuse, qui '
    + 'mérite d’être mieux connue.'),
  exemple('ex-68', 'chronique-des-annees-de-braise', 'compte-demo-5', '2026-11-21T19:15:00Z', 7, [7, 7, 9, 5], false,
    ['Une musique ample qui porte la fresque', 'Trop long, avec un fil qui se perd par moments'],
    'La musique ample porte la fresque et plusieurs tableaux collectifs sont magnifiques. Je l’ai trouvé trop long, '
    + 'avec un fil qui se perd par moments entre les époques et les lieux. Je retiens des images puissantes plus qu’un '
    + 'récit tenu.'),
  exemple('ex-69', 'chronique-des-annees-de-braise', 'compte-demo-6', '2026-12-02T21:35:00Z', 9, [9, 8, 9, 7], false,
    ['Un destin d’homme mêlé à celui d’un peuple', null],
    'Suivre un paysan qui perd sa terre permet de comprendre la colère de tout un peuple sans le moindre cours '
    + 'd’histoire. Ce destin d’homme mêlé à celui d’un peuple m’a beaucoup touché. Il faut le voir sur grand écran, si '
    + 'l’occasion se présente.'),
  exemple('ex-26', 'mad-max-fury-road', 'compte-demo-3', '2026-10-24T22:40:00Z', 9, [6, 8, 10, 10], false,
    ['Une poursuite où l’on ne se perd jamais', 'Un scénario qui tient en quelques lignes'],
    'Deux heures de poursuite presque continue, et pourtant on ne s’y perd jamais : la géographie de chaque scène est '
    + 'claire, les enjeux aussi. Le scénario tient en quelques lignes, mais les personnages existent par leurs gestes '
    + 'plus que par leurs dialogues. Les cascades, les couleurs saturées et le montage forment un vrai spectacle.'),
  exemple('ex-27', 'mad-max-fury-road', 'compte-demo-5', '2026-12-08T23:15:00Z', 6, [4, 7, 9, 7], false,
    ['Techniquement impressionnant', 'Une histoire trop mince, des poursuites qui se ressemblent'],
    'Techniquement impressionnant, je ne le conteste pas, mais l’histoire est trop mince pour me tenir en haleine sur '
    + 'toute la durée. Au bout d’une heure, les poursuites se ressemblent et j’attendais autre chose que de nouveaux '
    + 'véhicules. Les amateurs d’action pure y trouveront leur compte ; moi, j’étais saturé avant la fin.'),
  exemple('ex-34', 'mad-max-fury-road', 'compte-demo-1', '2026-11-05T21:15:00Z', 9, [7, 8, 10, 9], false,
    ['Des cascades réelles, qui pèsent leur poids', null],
    'On sent le métal, la poussière et le vent : les cascades semblent réelles, et chaque choc pèse son poids. Le film parle '
    + 'peu et montre tout, jusqu’à ce que raconte un simple regard entre deux conducteurs. J’en suis sorti fatigué et ravi, '
    + 'avec l’envie de revoir la grande poursuite du début pour comprendre comment elle a été construite.'),
  exemple('ex-35', 'mad-max-fury-road', 'compte-demo-2', '2026-11-16T19:50:00Z', 9, [7, 9, 9, 9], false,
    [null, 'Le héros du titre reste en retrait'],
    'La vraie surprise vient de l’héroïne, qui porte le film d’un bout à l’autre sans jamais expliquer ce qu’elle '
    + 'ressent. À côté d’elle, le héros du titre reste en retrait, et l’on peut le regretter. Le rythme laisse deux ou trois '
    + 'pauses bien placées, assez pour s’attacher à ceux qui fuient.'),
  exemple('ex-36', 'mad-max-fury-road', 'compte-demo-4', '2026-11-28T22:20:00Z', 8, [6, 7, 9, 8], false,
    [null, null],
    'Je retiens d’abord les images, ce désert orange et ces nuits bleues qu’on n’oublie pas. Le bruit continu des moteurs et '
    + 'de la musique m’a un peu fatigué, et j’aurais aimé m’arrêter plus longtemps auprès des personnages. Un très beau '
    + 'tour de manège malgré tout, que je referais sur le plus grand écran possible.'),
  exemple('ex-28', 'get-out', 'compte-demo-4', '2026-10-31T21:50:00Z', 8, [9, 9, 7, 8], false,
    ['Un malaise qui monte, et dont on rit jaune', 'Une dernière partie plus classique'],
    'Un film d’horreur qui fonctionne d’abord comme une comédie de malaise : chaque conversation polie sonne faux, et '
    + 'on rit jaune. La tension monte très progressivement, jusqu’à une dernière partie plus classique dans le genre, '
    + 'mais efficace. Un premier film d’une grande maîtrise, qui a beaucoup à dire sans faire la leçon.'),
  exemple('ex-70', 'get-out', 'compte-demo-1', '2026-10-11T22:20:00Z', 9, [10, 9, 8, 9], false,
    ['Des détails qui inquiètent bien avant que l’on comprenne', null],
    'Un sourire qui dure trop, une tasse de thé, une phrase aimable de travers : les détails inquiètent bien avant '
    + 'que l’on comprenne pourquoi. L’acteur principal fait passer le doute dans son seul regard. On a envie de le '
    + 'revoir pour tout vérifier.'),
  exemple('ex-71', 'get-out', 'compte-demo-2', '2026-11-02T21:00:00Z', 7, [7, 8, 7, 7], false,
    ['Une satire sociale qui vise juste', 'Des touches comiques qui cassent la peur'],
    'La satire sociale vise juste, surtout dans la fête du jardin où chaque compliment met mal à l’aise. Les touches '
    + 'comiques cassent parfois la peur, au moment où elle commençait à prendre. Un bon film, plus malin que '
    + 'terrifiant.'),
  exemple('ex-72', 'get-out', 'compte-demo-5', '2026-11-25T23:05:00Z', 8, [8, 9, 8, 8], false,
    ['Un acteur principal formidable', 'Quelques effets de sursaut inutiles'],
    'L’acteur principal est formidable, tout en politesse forcée et en inquiétude rentrée. Quelques effets de sursaut '
    + 'sont inutiles, car le malaise suffisait largement. La durée est parfaite et le film ne perd pas de temps.'),
  exemple('ex-73', 'get-out', 'compte-demo-6', '2026-12-05T22:45:00Z', 6, [6, 7, 6, 7], false,
    ['Une première heure très prenante', 'Une explication trop appuyée et moins effrayante'],
    'La première heure est très prenante, on cherche avec le héros ce qui cloche dans cette maison. L’explication m’a '
    + 'paru trop appuyée et moins effrayante que le mystère qui la précédait. Efficace, mais je m’attendais à plus '
    + 'après tout ce qu’on m’en avait dit.'),
  exemple('ex-29', 'amelie-poulain', 'compte-demo-6', '2026-11-08T16:05:00Z', 9, [8, 9, 10, 8], false,
    ['Une tendresse contagieuse pour les détails minuscules', 'On peut le trouver trop sucré'],
    'Une carte postale assumée de Paris, avec ses verts et ses rouges, ses objets et ses petites manies. Le film '
    + 'multiplie les trouvailles visuelles et les portraits express, avec une tendresse contagieuse. On peut le trouver '
    + 'trop sucré, mais j’aime sa façon de célébrer les détails minuscules de la vie quotidienne.'),
  exemple('ex-30', 'amelie-poulain', 'compte-demo-3', '2026-12-12T18:30:00Z', 5, [5, 7, 8, 5], false,
    ['L’inventivité de la mise en scène', 'Un Paris propre et sans aspérités, qui laisse à distance'],
    'Je reconnais l’inventivité de la mise en scène, mais ce Paris propre et sans aspérités m’a laissé à distance. '
    + 'L’accumulation de trouvailles finit par fatiguer, et le personnage principal m’a paru plus décoratif '
    + 'qu’attachant. Un film agréable à regarder, dont il ne me restait pas grand-chose quelques jours plus tard.'),
  exemple('ex-74', 'amelie-poulain', 'compte-demo-1', '2026-10-14T17:00:00Z', 10, [9, 10, 10, 9], false,
    ['Une actrice pleine de malice', null],
    'L’actrice est pleine de malice et regarde la caméra comme on fait une confidence. Chaque petite histoire en '
    + 'amène une autre, et le tout avance avec une légèreté qui fait du bien. Je le revois quand la semaine a été '
    + 'mauvaise.'),
  exemple('ex-75', 'amelie-poulain', 'compte-demo-2', '2026-11-01T20:10:00Z', 7, [6, 8, 9, 7], false,
    ['Une musique qui donne envie de se promener', 'Une voix off un peu envahissante'],
    'La musique donne envie de se promener et les couleurs sont un plaisir. La voix off est un peu envahissante et '
    + 'explique ce que l’image montrait déjà très bien. Un joli moment, que je ne rangerais pas parmi mes films '
    + 'préférés.'),
  exemple('ex-76', 'amelie-poulain', 'compte-demo-5', '2026-11-26T19:35:00Z', 3, [3, 6, 7, 4], false,
    ['Des couleurs soignées', 'Une gentillesse forcée qui m’a agacé'],
    'Les couleurs sont soignées et l’on sent un grand travail sur chaque objet. La gentillesse forcée m’a agacé très '
    + 'vite, comme les manies présentées une à une pour faire sourire. J’ai regardé l’heure plusieurs fois, ce n’est '
    + 'pas du tout pour moi.'),
  exemple('ex-31', 'fleabag', 'compte-demo-1', '2026-11-18T22:00:00Z', 10, [10, 10, 7, 10], false,
    ['Une phrase suffit à faire rire, puis à serrer la gorge', null],
    'Douze épisodes courts, sans une minute perdue. Les regards caméra, d’abord drôles, deviennent un procédé '
    + 'bouleversant au fil de la deuxième saison. L’écriture est d’une précision redoutable : une phrase suffit à faire '
    + 'rire puis à serrer la gorge. Une des rares séries qui savent s’arrêter au sommet de leur forme.', 2),
  exemple('ex-77', 'fleabag', 'compte-demo-2', '2026-10-03T21:40:00Z', 9, [10, 10, 7, 9], false,
    ['Une actrice qui nous prend à témoin avec génie', null],
    'Elle se tourne vers nous au milieu d’un repas, lève un sourcil, et l’on devient son complice. L’actrice nous '
    + 'prend à témoin avec génie, et le procédé ne s’use pas. Les épisodes sont si courts qu’on en regarde toujours un '
    + 'de plus.', 2),
  exemple('ex-78', 'fleabag', 'compte-demo-3', '2026-10-26T22:00:00Z', 8, [9, 9, 6, 8], false,
    ['Des dialogues vifs et cruels', 'Une première saison inégale'],
    'Les dialogues sont vifs et cruels, surtout à table, où la famille se blesse avec le sourire. La première saison '
    + 'est inégale et cherche un peu son ton. Quand elle le trouve, l’émotion surprend au détour d’une blague.', 2),
  exemple('ex-79', 'fleabag', 'compte-demo-4', '2026-11-23T20:50:00Z', 6, [7, 8, 6, 6], false,
    ['Un format court qui ne traîne pas', 'Un humour cru qui finit par lasser'],
    'Le format court ne traîne pas et les seconds rôles sont bien croqués. Cet humour cru a fini par me lasser, avec '
    + 'des situations gênantes qui s’enchaînent sans pause. Je vois ce qui plaît, je suis resté un peu à côté.', 1),
  exemple('ex-80', 'fleabag', 'compte-demo-6', '2026-12-06T21:15:00Z', 9, [9, 10, 7, 10], false,
    ['Un mélange de rire et de chagrin très juste', 'Trop peu d’épisodes pour la famille'],
    'Le mélange de rire et de chagrin est très juste, sans jamais demander la pitié. Il y a trop peu d’épisodes pour '
    + 'la famille, dont chaque membre mériterait davantage. C’est mon seul regret, et c’est plutôt bon signe.', 2),
  exemple('ex-32', 'chernobyl', 'compte-demo-4', '2026-11-13T20:30:00Z', 9, [9, 9, 10, 8], false,
    ['Une reconstitution d’une minutie qui donne le vertige', 'Des raccourcis historiques qui se discutent'],
    'La reconstitution est d’une minutie qui donne le vertige, des intérieurs soviétiques aux gestes des techniciens. '
    + 'La série explique des phénomènes complexes sans jamais perdre le spectateur, et montre le prix du mensonge '
    + 'institutionnel. Certains raccourcis historiques se discutent, mais l’ensemble reste d’une force rare.', 1),
  exemple('ex-81', 'chernobyl', 'compte-demo-1', '2026-10-23T21:50:00Z', 10, [10, 10, 10, 9], false,
    ['Une peur sourde qui ne lâche pas', null],
    'La peur est sourde et ne lâche pas : un bruit de compteur, une poussière dans la lumière, des hommes qui ne '
    + 'savent pas encore. Les acteurs jouent sans effets, ce qui rend le tout plus terrible. Cinq épisodes dont je suis '
    + 'sorti secoué.', 1),
  exemple('ex-82', 'chernobyl', 'compte-demo-2', '2026-11-06T22:40:00Z', 8, [8, 9, 9, 7], false,
    ['Des acteurs très convaincants', 'Des scènes difficiles à supporter'],
    'Les acteurs sont très convaincants, en particulier dans les réunions où personne n’ose dire la vérité. Certaines '
    + 'scènes sont difficiles à supporter et je n’ai pas pu tout regarder d’une traite. Une série dure, et utile pour '
    + 'comprendre.', 1),
  exemple('ex-83', 'chernobyl', 'compte-demo-3', '2026-11-22T20:15:00Z', 7, [7, 8, 9, 7], false,
    ['Une image grise et un son qui glacent', 'Des responsables dessinés à gros traits'],
    'L’image grise et le son glacent le sang dès le premier épisode. Les responsables sont dessinés à gros traits, ce '
    + 'qui rend le conflit plus simple qu’il ne devait l’être. La série reste prenante, à condition de se rappeler que '
    + 'c’est une fiction.', 1),
  exemple('ex-84', 'chernobyl', 'compte-demo-6', '2026-12-03T21:25:00Z', 9, [9, 9, 10, 8], false,
    ['Un propos clair sur le prix du mensonge', 'L’anglais parlé par tous les personnages surprend'],
    'Le propos sur le prix du mensonge est clair sans devenir un discours, et les gestes des gens ordinaires touchent '
    + 'beaucoup. L’anglais parlé par tous les personnages surprend au début, puis on l’oublie. Je la conseille à ceux '
    + 'qui supportent la tension.', 1),
  exemple('ex-33', 'rashomon', 'compte-demo-5', '2026-10-17T17:10:00Z', 8, [9, 8, 8, 7], false,
    ['Des récits contradictoires qui s’enchaînent sans lourdeur', null],
    'Le principe des versions contradictoires est devenu si célèbre qu’on oublie à quel point le film est aussi une '
    + 'affaire de lumière, de forêt et de visages. Les récits successifs s’enchaînent sans lourdeur, et la question de '
    + 'la vérité reste ouverte. Un film court et dense, qui supporte très bien plusieurs visionnages.'),
  exemple('ex-85', 'rashomon', 'compte-demo-1', '2026-10-02T19:00:00Z', 9, [9, 9, 9, 8], false,
    ['La lumière à travers les feuillages', null],
    'La lumière à travers les feuillages est à elle seule une raison de le voir : on ne sait jamais très bien ce que '
    + 'l’on a sous les yeux. Chaque témoin paraît sincère pendant qu’il parle. J’en discute encore avec la personne qui '
    + 'me l’a montré.'),
  exemple('ex-86', 'rashomon', 'compte-demo-2', '2026-11-09T18:20:00Z', 7, [8, 6, 8, 6], false,
    ['Une idée de départ qui fait réfléchir', 'Un jeu très théâtral qui déroute'],
    'L’idée de départ fait réfléchir à ce que chacun arrange quand il raconte. Le jeu très théâtral m’a dérouté, avec '
    + 'des rires et des cris que je n’attendais pas. On s’y habitue en partie, et la durée courte aide beaucoup.'),
  exemple('ex-87', 'rashomon', 'compte-demo-3', '2026-11-30T21:05:00Z', 10, [10, 9, 10, 8], false,
    ['Un récit court, dense et toujours clair', null],
    'En moins d’une heure et demie, le film pose une question immense sans jamais embrouiller le spectateur. Le récit '
    + 'est court, dense et toujours clair, et la pluie sous la grande porte encadre tout cela à merveille. Je ne '
    + 'changerais rien.'),
  exemple('ex-88', 'rashomon', 'compte-demo-6', '2026-12-07T17:45:00Z', 6, [8, 7, 8, 4], false,
    ['Des cadrages d’une grande modernité', 'Une répétition qui finit par peser'],
    'Les cadrages sont d’une grande modernité, et la caméra court dans la forêt avec une liberté étonnante. Entendre '
    + 'plusieurs fois la même affaire finit par peser, malgré les différences. Je l’admire davantage que je ne l’ai '
    + 'aimé.'),
]);
