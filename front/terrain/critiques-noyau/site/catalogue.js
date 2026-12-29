// Catalogue de démonstration : 43 œuvres écrites à la main, de pays et d'époques variés.
// - Les faits (année, réalisation ou création, pays, durée, saisons) sont publics ; l'identifiant Wikidata de chaque
//   fiche a été vérifié par une recherche le 22/12/2026, et la durée vient de la notice quand la recherche la donnait
//   (le détail, et ce qui reste à revérifier : DONNEES.md).
// - Aucune affiche ni image : la page dessine une vignette en CSS.
// - Chaque résumé tient en deux phrases écrites pour ce site, sans divulgâcher.
// Pour une série, `duree` est la durée habituelle d'un épisode (environ), `annee` et `anneeFin` les années de diffusion.

export const GENRES = Object.freeze([
  'action', 'animation', 'aventure', 'comédie', 'comédie dramatique', 'drame', 'espionnage', 'fantastique',
  'guerre', 'historique', 'horreur', 'musical', 'mystère', 'policier', 'romance', 'satire', 'science-fiction',
  'sport', 'thriller', 'western',
]);

function film(id, titre, titreOriginal, transcription, annee, auteurs, pays, duree, genres, wikidata, resume) {
  return Object.freeze({
    id, type: 'film', titre, titreOriginal, transcription, annee, anneeFin: null, role: 'realisation',
    auteurs: Object.freeze(auteurs), pays: Object.freeze(pays), duree, saisons: null, episodes: null,
    genres: Object.freeze(genres), wikidata, resume,
  });
}

function serie(id, titre, titreOriginal, transcription, annee, anneeFin, auteurs, role, pays, duree, saisons,
  episodes, genres, wikidata, resume) {
  return Object.freeze({
    id, type: 'serie', titre, titreOriginal, transcription, annee, anneeFin, role,
    auteurs: Object.freeze(auteurs), pays: Object.freeze(pays), duree, saisons, episodes,
    genres: Object.freeze(genres), wikidata, resume,
  });
}

export const CATALOGUE = Object.freeze([
  film('temps-modernes', 'Les Temps modernes', 'Modern Times', '', 1936, ['Charlie Chaplin'], ['États-Unis'], 99,
    ['comédie', 'drame', 'satire'], 'Q45602',
    'Un ouvrier à la chaîne, épuisé par les cadences de l’usine, enchaîne les petits boulots et les ennuis dans une '
    + 'ville frappée par la crise. Chaplin y mêle le burlesque et la satire du travail mécanisé, presque sans dialogue.'),
  film('citizen-kane', 'Citizen Kane', 'Citizen Kane', '', 1941, ['Orson Welles'], ['États-Unis'], 119,
    ['drame', 'mystère'], 'Q24815',
    'À la mort d’un magnat de la presse, un journaliste cherche le sens de son dernier mot en interrogeant ceux qui '
    + 'l’ont connu. Le récit avance par témoignages successifs, avec une mise en scène qui a marqué l’histoire du cinéma.'),
  film('voleur-de-bicyclette', 'Le Voleur de bicyclette', 'Ladri di biciclette', '', 1948, ['Vittorio De Sica'],
    ['Italie'], 90, ['drame'], 'Q172837',
    'Dans la Rome de l’après-guerre, un chômeur décroche enfin un emploi qui exige une bicyclette, et on la lui vole '
    + 'dès le premier jour. Avec son jeune fils, il parcourt la ville pour la retrouver.'),
  film('rashomon', 'Rashōmon', '羅生門', 'Rashōmon', 1950, ['Akira Kurosawa'], ['Japon'], 88,
    ['drame', 'mystère'], 'Q135465',
    'Sous une pluie battante, trois hommes abrités par une porte en ruine évoquent un crime commis dans la forêt. '
    + 'Chaque témoin en donne une version différente, et le film laisse le spectateur juger.'),
  film('voyage-a-tokyo', 'Voyage à Tokyo', '東京物語', 'Tōkyō monogatari', 1953, ['Yasujirō Ozu'], ['Japon'], 136,
    ['drame'], 'Q26060',
    'Un couple âgé quitte sa petite ville pour rendre visite à ses enfants installés à Tokyo, trop occupés pour le '
    + 'recevoir. Ozu observe avec une grande retenue la distance qui s’installe entre les générations.'),
  film('sept-samourais', 'Les Sept Samouraïs', '七人の侍', 'Shichinin no samurai', 1954, ['Akira Kurosawa'],
    ['Japon'], 207, ['action', 'aventure', 'drame'], 'Q189540',
    'Menacés par des bandits qui reviendront après la récolte, des paysans cherchent des samouraïs prêts à les '
    + 'défendre contre un peu de riz. Le film prend le temps de réunir sa troupe avant le siège du village.'),
  film('pather-panchali', 'Pather Panchali', 'পথের পাঁচালী', 'Pather Panchali', 1955, ['Satyajit Ray'], ['Inde'],
    null, ['drame'], 'Q622380',
    'Dans un village du Bengale, une famille pauvre vit au rythme des saisons et des espoirs du père. Le récit suit '
    + 'l’enfance d’Apu et de sa sœur aînée, entre jeux, privations et découvertes.'),
  film('septieme-sceau', 'Le Septième Sceau', 'Det sjunde inseglet', '', 1957, ['Ingmar Bergman'], ['Suède'], 96,
    ['drame', 'fantastique', 'historique'], 'Q217189',
    'De retour des croisades, un chevalier trouve la Mort qui l’attend et lui propose une partie d’échecs pour gagner '
    + 'du temps. Sur les routes d’une Suède frappée par la peste, il croise des comédiens, des pèlerins et des fanatiques.'),
  film('quand-passent-les-cigognes', 'Quand passent les cigognes', 'Летят журавли', 'Letiat jouravli', 1957,
    ['Mikhaïl Kalatozov'], ['URSS'], 97, ['drame', 'guerre', 'romance'], 'Q714524',
    'À Moscou, deux jeunes amoureux voient leurs projets bouleversés quand la guerre éclate en 1941. Le film suit '
    + 'celle qui attend, portée par une caméra d’une liberté étonnante pour l’époque.'),
  film('vertigo', 'Sueurs froides', 'Vertigo', '', 1958, ['Alfred Hitchcock'], ['États-Unis'], 128,
    ['thriller', 'mystère', 'romance'], 'Q202548',
    'À la demande d’un ancien camarade, un policier à la retraite sujet au vertige accepte de suivre l’épouse de '
    + 'celui-ci, dont le comportement l’inquiète. San Francisco devient le décor d’une obsession qui le dépasse.'),
  film('quatre-cents-coups', 'Les Quatre Cents Coups', 'Les Quatre Cents Coups', '', 1959, ['François Truffaut'],
    ['France'], 99, ['drame'], 'Q162331',
    'Antoine, un jeune Parisien, accumule les bêtises entre une école qui le punit et des parents qui le comprennent '
    + 'mal. Truffaut filme l’enfance sans attendrissement, à hauteur de son personnage.'),
  film('a-bout-de-souffle', 'À bout de souffle', 'À bout de souffle', '', 1960, ['Jean-Luc Godard'], ['France'], 87,
    ['policier', 'drame', 'romance'], 'Q86427',
    'Un petit voyou en cavale à Paris retrouve une étudiante américaine qui vend des journaux sur les Champs-Élysées. '
    + 'Godard bouscule les règles du montage et signe l’un des films manifestes de la Nouvelle Vague.'),
  film('cleo-de-5-a-7', 'Cléo de 5 à 7', 'Cléo de 5 à 7', '', 1962, ['Agnès Varda'], ['France', 'Italie'], 90,
    ['drame'], 'Q1199628',
    'Une jeune chanteuse qui attend le résultat d’un examen médical erre dans Paris tout un après-midi. Le film épouse '
    + 'presque le temps réel de son attente, au fil des rencontres et des inquiétudes.'),
  film('bataille-d-alger', 'La Bataille d’Alger', 'La battaglia di Algeri', '', 1966, ['Gillo Pontecorvo'],
    ['Italie', 'Algérie'], 117, ['guerre', 'drame', 'historique'], 'Q784812',
    'Dans la casbah d’Alger, de 1954 à 1957, le film retrace l’affrontement entre les combattants du FLN et les '
    + 'parachutistes français. Tourné sur les lieux avec de nombreux habitants, il prend la forme d’une chronique '
    + 'proche du reportage.'),
  film('le-parrain', 'Le Parrain', 'The Godfather', '', 1972, ['Francis Ford Coppola'], ['États-Unis'], 175,
    ['policier', 'drame'], 'Q47703',
    'À New York, après la Seconde Guerre mondiale, le chef d’une famille mafieuse doit penser à sa succession alors '
    + 'qu’une guerre entre clans se prépare. Son plus jeune fils, qui voulait se tenir à l’écart, se trouve entraîné.'),
  film('chronique-des-annees-de-braise', 'Chronique des années de braise', 'وقائع سنين الجمر', '', 1975,
    ['Mohammed Lakhdar-Hamina'], ['Algérie'], 177, ['drame', 'historique', 'guerre'], 'Q2713929',
    'Des années 1930 jusqu’au déclenchement de la guerre d’indépendance, le film suit un paysan algérien chassé de sa '
    + 'terre par la sécheresse et l’injustice coloniale. Une fresque ample, récompensée par la Palme d’or en 1975.'),
  film('alien', 'Alien, le huitième passager', 'Alien', '', 1979, ['Ridley Scott'], ['Royaume-Uni', 'États-Unis'],
    117, ['science-fiction', 'horreur'], 'Q103569',
    'L’équipage d’un vaisseau de commerce, réveillé en pleine route, se déroute vers une planète d’où provient un '
    + 'signal inconnu. Ce qu’il en rapporte transforme le voyage du retour en huis clos angoissant.'),
  film('tombeau-des-lucioles', 'Le Tombeau des lucioles', '火垂るの墓', 'Hotaru no haka', 1988, ['Isao Takahata'],
    ['Japon'], 93, ['animation', 'drame', 'guerre'], 'Q274520',
    'À la fin de la Seconde Guerre mondiale, après un bombardement de Kobe, un adolescent et sa petite sœur tentent de '
    + 'survivre seuls. Un film d’animation d’une grande douceur sur un sujet d’une grande dureté.'),
  film('in-the-mood-for-love', 'In the Mood for Love', '花樣年華', '', 2000, ['Wong Kar-wai'], ['Hong Kong'], 98,
    ['drame', 'romance'], 'Q1056853',
    'Hong Kong, 1962 : deux voisins de palier découvrent que leurs conjoints respectifs les trompent ensemble. Ils se '
    + 'rapprochent en s’interdisant de leur ressembler.'),
  film('voyage-de-chihiro', 'Le Voyage de Chihiro', '千と千尋の神隠し', 'Sen to Chihiro no kamikakushi', 2001,
    ['Hayao Miyazaki'], ['Japon'], 125, ['animation', 'fantastique', 'aventure'], 'Q155653',
    'En route vers leur nouvelle maison, une fillette et ses parents s’égarent dans un monde peuplé d’esprits. Pour '
    + 'sauver les siens, elle doit travailler dans un établissement de bains tenu par une sorcière.'),
  film('amelie-poulain', 'Le Fabuleux Destin d’Amélie Poulain', 'Le Fabuleux Destin d’Amélie Poulain', '', 2001,
    ['Jean-Pierre Jeunet'], ['France'], 122, ['comédie', 'romance'], 'Q484048',
    'À Montmartre, une serveuse discrète décide d’améliorer en secret la vie des gens qui l’entourent. Elle tarde '
    + 'pourtant à s’occuper de la sienne.'),
  film('lagaan', 'Lagaan', 'लगान', 'Lagaan', 2001, ['Ashutosh Gowariker'], ['Inde'], 224,
    ['drame', 'sport', 'musical', 'historique'], 'Q843949',
    'À la fin du XIXe siècle, dans un village indien écrasé par l’impôt, un jeune paysan relève le défi lancé par un '
    + 'officier britannique. L’enjeu d’un match de cricket, sport que les villageois ignorent, est l’impôt lui-même.'),
  film('cite-de-dieu', 'La Cité de Dieu', 'Cidade de Deus', '', 2002, ['Fernando Meirelles', 'Kátia Lund'],
    ['Brésil'], 128, ['policier', 'drame'], 'Q220741',
    'Dans une favela de Rio, des années 1960 aux années 1980, un garçon qui rêve de devenir photographe voit grandir '
    + 'autour de lui la violence des gangs. Le récit, nerveux et foisonnant, s’inspire d’un roman tiré de faits réels.'),
  film('old-boy', 'Old Boy', '올드보이', 'Oldeuboi', 2003, ['Park Chan-wook'], ['Corée du Sud'], 116,
    ['thriller', 'action', 'mystère'], 'Q475693',
    'Un homme est enfermé pendant quinze ans dans une chambre sans savoir pourquoi, puis relâché du jour au lendemain. '
    + 'Il n’a plus qu’une idée : comprendre qui l’a retenu, et pour quelle raison.'),
  film('labyrinthe-de-pan', 'Le Labyrinthe de Pan', 'El laberinto del fauno', '', 2006, ['Guillermo del Toro'],
    ['Mexique', 'Espagne'], 118, ['fantastique', 'drame', 'guerre'], 'Q216006',
    'En 1944, dans l’Espagne d’après la guerre civile, une fillette s’installe avec sa mère chez un capitaine '
    + 'franquiste. Elle découvre près de la maison un labyrinthe et une créature qui lui confie trois épreuves.'),
  film('une-separation', 'Une séparation', 'جدایی نادر از سیمین', 'Jodaeiye Nader az Simin', 2011,
    ['Asghar Farhadi'], ['Iran'], 123, ['drame'], 'Q640561',
    'À Téhéran, un couple se sépare parce que la femme veut quitter le pays et que le mari refuse d’abandonner son père '
    + 'malade. L’embauche d’une aide à domicile déclenche un engrenage où chacun a ses raisons.'),
  film('timbuktu', 'Timbuktu', 'Timbuktu', '', 2014, ['Abderrahmane Sissako'], ['Mauritanie', 'France'], 97,
    ['drame'], 'Q16653473',
    'Près de Tombouctou, un éleveur vit paisiblement sous la tente avec sa famille, tandis que des djihadistes '
    + 'imposent leur loi à la ville. Le film oppose la beauté des lieux à l’absurdité des interdits.'),
  film('mad-max-fury-road', 'Mad Max: Fury Road', 'Mad Max: Fury Road', '', 2015, ['George Miller'],
    ['Australie', 'États-Unis'], 120, ['action', 'science-fiction', 'aventure'], 'Q1757288',
    'Dans un désert ravagé, une guerrière s’enfuit avec les captives d’un tyran, et un homme hanté par son passé se '
    + 'retrouve embarqué dans sa fuite. Le film tient presque tout entier dans une seule course-poursuite.'),
  film('get-out', 'Get Out', 'Get Out', '', 2017, ['Jordan Peele'], ['États-Unis'], 104,
    ['horreur', 'thriller', 'satire'], 'Q25136235',
    'Un jeune photographe accompagne sa compagne pour un week-end chez les parents de celle-ci, dans une belle maison '
    + 'de campagne. L’accueil est chaleureux, presque trop, et le malaise grandit.'),
  film('roma', 'Roma', 'Roma', '', 2018, ['Alfonso Cuarón'], ['Mexique'], 135, ['drame'], 'Q27959455',
    'À Mexico, au début des années 1970, le film suit le quotidien d’une employée de maison au service d’une famille '
    + 'de la classe moyenne. Cuarón filme en noir et blanc des souvenirs proches des siens.'),
  film('parasite', 'Parasite', '기생충', 'Gisaengchung', 2019, ['Bong Joon-ho'], ['Corée du Sud'], 132,
    ['thriller', 'satire', 'drame'], 'Q61448040',
    'Une famille sans le sou se fait embaucher, l’un après l’autre, au service d’une famille riche en se faisant '
    + 'passer pour des employés qualifiés. Le stratagème fonctionne, jusqu’à un certain point.'),
  film('portrait-jeune-fille-en-feu', 'Portrait de la jeune fille en feu', 'Portrait de la jeune fille en feu', '',
    2019, ['Céline Sciamma'], ['France'], 121, ['drame', 'romance', 'historique'], 'Q63246568',
    'En 1770, une peintre est envoyée sur une île bretonne pour faire en secret le portrait de mariage d’une jeune '
    + 'femme qui refuse de poser. Elle l’observe le jour pour la peindre la nuit.'),

  serie('le-prisonnier', 'Le Prisonnier', 'The Prisoner', '', 1967, 1968, ['Patrick McGoohan', 'George Markstein'],
    'creation', ['Royaume-Uni'], 50, 1, 17, ['science-fiction', 'espionnage', 'mystère'], 'Q714753',
    'Un agent secret démissionne avec fracas, puis se réveille dans un village étrange dont personne ne sort et où '
    + 'chacun porte un numéro. Épisode après épisode, il refuse de dire pourquoi il est parti.'),
  serie('les-soprano', 'Les Soprano', 'The Sopranos', '', 1999, 2007, ['David Chase'], 'creation', ['États-Unis'], 55,
    6, 86, ['policier', 'drame'], 'Q23628',
    'Un chef mafieux du New Jersey commence à consulter une psychiatre après des crises d’angoisse. La série mêle le '
    + 'crime organisé et la vie de famille la plus ordinaire.'),
  serie('sur-ecoute', 'Sur écoute', 'The Wire', '', 2002, 2008, ['David Simon'], 'creation', ['États-Unis'], 60, 5,
    60, ['policier', 'drame'], 'Q478360',
    'À Baltimore, une unité de police met sur écoute un réseau de trafiquants de drogue. Saison après saison, la série '
    + 'élargit le regard au port, à la mairie, à l’école et à la presse.'),
  serie('breaking-bad', 'Breaking Bad', 'Breaking Bad', '', 2008, 2013, ['Vince Gilligan'], 'creation',
    ['États-Unis'], 47, 5, 62, ['policier', 'drame', 'thriller'], 'Q1079',
    'À Albuquerque, un professeur de chimie apprend qu’il est gravement malade et se met à fabriquer de la drogue pour '
    + 'assurer l’avenir des siens. Il découvre en chemin un goût du pouvoir qu’il ne se connaissait pas.'),
  serie('les-revenants', 'Les Revenants', 'Les Revenants', '', 2012, 2015, ['Fabrice Gobert'], 'creation',
    ['France'], 52, 2, 16, ['fantastique', 'drame', 'mystère'], 'Q3853767',
    'Dans une petite ville de montagne, des morts reviennent un jour sans avoir vieilli, comme si de rien n’était. '
    + 'Leurs proches doivent composer avec ce retour impossible.'),
  serie('bureau-des-legendes', 'Le Bureau des légendes', 'Le Bureau des légendes', '', 2015, 2020, ['Éric Rochant'],
    'creation', ['France'], 52, 5, 50, ['espionnage', 'drame', 'thriller'], 'Q19593743',
    'À Paris, un service de la DGSE forme et suit des agents qui vivent à l’étranger sous une fausse identité. Le '
    + 'retour de l’un d’eux, après six ans de mission, met toute la maison sous tension.'),
  serie('fleabag', 'Fleabag', 'Fleabag', '', 2016, 2019, ['Phoebe Waller-Bridge'], 'creation', ['Royaume-Uni'], 27,
    2, 12, ['comédie dramatique'], 'Q16868648',
    'À Londres, une jeune femme drôle et désemparée tient un café en difficulté et multiplie les mauvaises décisions. '
    + 'Elle s’adresse directement au spectateur, avec qui elle partage ce qu’elle cache aux autres.'),
  serie('dark', 'Dark', 'Dark', '', 2017, 2020, ['Baran bo Odar', 'Jantje Friese'], 'creation', ['Allemagne'], 55, 3,
    26, ['science-fiction', 'mystère', 'drame'], 'Q28443710',
    'Dans une petite ville allemande, la disparition d’un enfant réveille des secrets qui relient quatre familles sur '
    + 'plusieurs générations. L’enquête prend vite un tour qui dépasse la simple affaire criminelle.'),
  serie('chernobyl', 'Chernobyl', 'Chernobyl', '', 2019, 2019, ['Craig Mazin'], 'creation',
    ['États-Unis', 'Royaume-Uni'], 65, 1, 5, ['drame', 'historique'], 'Q48741246',
    'En avril 1986, l’explosion d’un réacteur de la centrale de Tchernobyl déclenche une catastrophe que les autorités '
    + 'soviétiques tentent d’abord de minimiser. La minisérie suit ceux qui cherchent à comprendre et à contenir '
    + 'l’accident.'),
  serie('cowboy-bebop', 'Cowboy Bebop', 'カウボーイビバップ', 'Kaubōi Bibappu', 1998, 1999, ['Shin’ichirō Watanabe'],
    'realisation', ['Japon'], 24, 1, 26, ['animation', 'science-fiction', 'western', 'policier'], 'Q101244908',
    'En 2071, un petit équipage de chasseurs de primes sillonne le système solaire à bord d’un vaisseau fatigué. Chaque '
    + 'épisode mêle polar, western et jazz, autour de personnages poursuivis par leur passé.'),
  serie('kingdom', 'Kingdom', '킹덤', 'Kingdeom', 2019, 2020, ['Kim Eun-hee'], 'creation', ['Corée du Sud'], 45, 2, 12,
    ['horreur', 'historique', 'thriller'], 'Q30947892',
    'Dans la Corée de l’époque Joseon, un prince héritier menacé par une cour hostile enquête sur l’étrange maladie du '
    + 'roi. Il découvre une épidémie qui transforme les morts en créatures affamées.'),
]);
