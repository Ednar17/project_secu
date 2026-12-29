// Conduire un vrai navigateur sans fenêtre, pour mesurer et photographier. Rien à installer : Edge est déjà sur un PC Windows, et il
// se commande par un tuyau (« --remote-debugging-pipe »), un message JSON à la fois. Aucun port n'est ouvert.
//
// L'image : une voiture-école à doubles commandes. Le navigateur roule comme pour quelqu'un ; nous tenons le second volant.
//
// Il a son dossier à lui, neuf et temporaire : ni l'historique ni les sessions de la personne ne sont lus.

import { spawn } from 'node:child_process';
import { existsSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

const { ProgramFiles, 'ProgramFiles(x86)': ProgramFiles86, NAVIGATEUR } = process.env;

/** Un navigateur de la famille Chromium présent sur la machine, ou null. NAVIGATEUR=chemin passe devant. */
export function trouverUnNavigateur() {
  return [NAVIGATEUR, ...[ProgramFiles86, ProgramFiles].filter(Boolean).map((d) => path.join(d, 'Microsoft', 'Edge', 'Application', 'msedge.exe'))]
    .find((chemin) => chemin && existsSync(chemin)) ?? null;
}

/**
 * Ouvre une page. Rend de quoi la conduire, et `fermer()`, à appeler quoi qu'il arrive.
 * @param {string} adresse
 * @param {{ largeur?: number, hauteur?: number, calme?: boolean }} [reglages] `calme` : le système demande moins de mouvement
 */
export async function conduire(adresse, { largeur = 1280, hauteur = 900, calme = false } = {}) {
  const executable = trouverUnNavigateur();
  if (executable === null) {
    throw new Error('Aucun navigateur trouvé : donner son chemin dans NAVIGATEUR.');
  }
  const dossier = mkdtempSync(path.join(tmpdir(), 'nervure-navigateur-'));
  // Sans « --edge-skip-compat-layer-relaunch », Edge se relance lui-même : le premier processus finit, et le tuyau avec lui.
  const processus = spawn(executable, ['--headless=new', '--edge-skip-compat-layer-relaunch', '--remote-debugging-pipe', `--user-data-dir=${dossier}`, '--no-first-run',
    '--no-default-browser-check', '--disable-extensions',
    '--disable-component-extensions-with-background-pages', '--disable-background-networking', '--disable-sync', 'about:blank'],
  { stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe'], windowsHide: true });
  const [, , , versLui, deLui] = processus.stdio;

  const attentes = new Map();
  const ecouteurs = new Set();
  let numero = 0;
  let reste = '';
  deLui.setEncoding('utf8');
  deLui.on('data', (morceau) => {
    const messages = (reste + morceau).split('\0');
    reste = messages.pop();
    for (const message of messages.map((m) => JSON.parse(m))) {
      const attente = attentes.get(message.id);
      attentes.delete(message.id);
      if (message.error) {
        attente?.rejeter(new Error(message.error.message));
      } else {
        attente?.resoudre(message.result);
      }
      ecouteurs.forEach((ecouteur) => ecouteur(message));
    }
  });
  const ferme = new Promise((resoudre) => {
    processus.once('exit', () => {
      attentes.forEach(({ rejeter }) => rejeter(new Error('Le navigateur s’est fermé.')));
      resoudre();
    });
  });
  versLui.on('error', () => {});

  let sessionId;
  const demander = (method, params = {}) => new Promise((resoudre, rejeter) => {
    numero += 1;
    attentes.set(numero, { resoudre, rejeter });
    versLui.write(`${JSON.stringify({ id: numero, method, params, ...(sessionId ? { sessionId } : {}) })}\0`);
  });

  /** Attend un message du navigateur, dix secondes au plus. */
  const attendre = (method) => new Promise((resoudre, rejeter) => {
    const minuterie = setTimeout(() => rejeter(new Error(`Rien reçu : ${method}.`)), 10000);
    const ecouteur = (message) => {
      if (message.method === method) {
        clearTimeout(minuterie);
        ecouteurs.delete(ecouteur);
        resoudre(message.params);
      }
    };
    ecouteurs.add(ecouteur);
  });

  async function fermer() {
    const force = setTimeout(() => processus.kill(), 3000);
    const session = sessionId;
    sessionId = undefined;
    if (session !== undefined || processus.exitCode === null) {
      demander('Browser.close').catch(() => {});
    }
    await ferme;
    clearTimeout(force);
    // Windows garde parfois un fichier quelques secondes après la fin du navigateur. Une série d'essais ne s'arrête pas pour cela.
    try {
      rmSync(dossier, { recursive: true, force: true, maxRetries: 10, retryDelay: 200 });
    } catch (erreur) {
      console.error(`Dossier temporaire laissé : ${dossier} (${erreur.code})`);
    }
  }

  /** Les fautes de la page : exceptions, erreurs de la console, refus de la politique de sécurité. */
  const erreurs = [];
  ecouteurs.add(({ method, params }) => {
    if (method === 'Runtime.exceptionThrown') {
      erreurs.push(params.exceptionDetails.exception?.description ?? params.exceptionDetails.text);
    } else if (method === 'Log.entryAdded' && params.entry.level === 'error') {
      erreurs.push(params.entry.text);
    } else if (method === 'Runtime.consoleAPICalled' && params.type === 'error') {
      erreurs.push(params.args.map((a) => a.value ?? a.description).join(' '));
    }
  });

  try {
    const { targetInfos } = await demander('Target.getTargets');
    const { targetId } = targetInfos.find((c) => c.type === 'page') ?? await demander('Target.createTarget', { url: 'about:blank' });
    ({ sessionId } = await demander('Target.attachToTarget', { targetId, flatten: true }));
    for (const domaine of ['Page', 'Runtime', 'Log', 'Performance']) {
      await demander(`${domaine}.enable`);
    }
    await demander('Emulation.setDeviceMetricsOverride', { width: largeur, height: hauteur, deviceScaleFactor: 1, mobile: false });
    await demander('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: calme ? 'reduce' : 'no-preference' }] });
    const chargee = attendre('Page.loadEventFired');
    await demander('Page.navigate', { url: adresse });
    await chargee;
  } catch (erreur) {
    await fermer();
    throw erreur;
  }

  /** Joue une expression dans la page et rend sa valeur. */
  const jouer = async (expression) => {
    const { result, exceptionDetails } = await demander('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true });
    if (exceptionDetails) {
      throw new Error(exceptionDetails.exception?.description ?? exceptionDetails.text);
    }
    return result.value;
  };
  return {
    demander, jouer, erreurs, fermer,
    /** Un vrai clic, à l'endroit donné. */
    async cliquer(x, y) {
      for (const type of ['mouseMoved', 'mousePressed', 'mouseReleased']) {
        await demander('Input.dispatchMouseEvent', { type, x, y, button: type === 'mouseMoved' ? 'none' : 'left', clickCount: type === 'mouseMoved' ? 0 : 1 });
      }
    },
    /** Les compteurs du navigateur : mises en page, calculs de style, temps passé sur le fil principal. */
    async compteurs() {
      const { metrics } = await demander('Performance.getMetrics');
      return Object.fromEntries(metrics.map(({ name, value }) => [name, value]));
    },
    /** Ce que le navigateur a fait pendant `agir`, événement par événement : le même relevé que l'onglet « Performance ». */
    async tracer(agir) {
      const evenements = [];
      const ecouteur = ({ method, params }) => {
        if (method === 'Tracing.dataCollected') {
          evenements.push(...params.value);
        }
      };
      ecouteurs.add(ecouteur);
      try {
        await demander('Tracing.start', { transferMode: 'ReportEvents', categories: 'devtools.timeline,disabled-by-default-devtools.timeline,cc,viz,gpu,blink.user_timing' });
        await agir();
        const complet = attendre('Tracing.tracingComplete');
        await demander('Tracing.end');
        await complet;
      } finally {
        ecouteurs.delete(ecouteur);
      }
      return evenements;
    },
    /** Une photo de la fenêtre, en PNG. */
    async photographier() {
      return Buffer.from((await demander('Page.captureScreenshot', { format: 'png' })).data, 'base64');
    },
  };
}
