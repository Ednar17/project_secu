Version française : [PASSATION.fr.md](PASSATION.fr.md)

# Handover

This document is enough to take the project over in your own session, with or without a coding assistant. Everything you need is in this repository.
The code, the comments and the error messages are in French.

## 1. The project, and what exists

A language to write the backend of a website, with security checked at compile time; an interface core; a website that serves as a real example.
This is a prototype: it runs on the computer where you start it and is not ready for the Internet.

The main steps, already done:

1. **The language**: tables, types, access rules, and a compiler that rejects a program without rules.
2. **The schema**: the compiler writes the PostgreSQL database and its access rules, row by row.
3. **The routes**: they are compiled into a WebAssembly module, with a manifest and a report in French for a person to read.
4. **The server**: it loads the module and serves its routes over HTTP: paged reads, creations, edits, deletions.
5. **Accounts**: sign-up, login, sessions, quotas.
6. **Several servers**: they can share a single database.
7. **The front, Nervure**: signals, elements, lists, motion, page transitions, canvas drawings.
8. **The website, Unisson**: catalogue taken from Wikidata, search, title pages, rating scale explained, comparisons, critical reception, AI summary on a few title pages, accounts open when the site runs on the backend.

## 2. Map of the repository

| Where | What |
|---|---|
| `backend/compilateur/src` | The compiler: reading, checks, then writing the schema, the module, the manifest and the report |
| `backend/compilateur/tests` | Its tests |
| `backend/hote` | The server and its tests (`banc`, `accord`, `http`, `base`) |
| `backend/exemples` | `.lg` programs; those in `refuses/` must be rejected; `unisson/` is the backend of the website |
| `backend/docs` | What a request costs, and the complexity of each operation |
| `front/noyau`, `mouvements`, `transitions`, `graphique` | Nervure |
| `front/version-figee` | The version of Nervure delivered to websites |
| `front/essais` | Its tests |
| `site/site` | The pages of Unisson |
| `site/serveur` | The small catalogue server |
| `site/front-maison` | The copy of `front/version-figee`: do not edit it by hand |
| `site/tests` | The tests of the website |
| `site/essais-reels` | The whole website on the real backend and a real database, in one command; its tests in a browser |
| `site/CONTRAT.md` | What the website expects from the backend |
| `docs` | The documentation, to open in a browser |
| `.github` | Continuous integration, and the task and pull request templates |

## 3. Install, build, test

| Part | To install | Commands, from the root |
|---|---|---|
| Front | Node 18 or later | `cd front`, then `npm test` |
| Site | Node 18.15 or later | `cd site`, then `npm test`; to see it: `node site/serveur/serveur.js` from the root, then `http://127.0.0.1:8417/`. With the accounts: `powershell -NoProfile -ExecutionPolicy Bypass -File site\essais-reels\lancer.ps1 -Site`, then `http://127.0.0.1:8420/` |
| Backend | Windows, PowerShell 5.1, a JDK 17 or later | `powershell -NoProfile -File backend\construire.ps1`, then `powershell -NoProfile -File backend\tester.ps1` |

The front and the website have no package to install: no `npm install`.

The full backend suites also need PostgreSQL, its Java driver and the Endive WebAssembly engine. The versions and folders are in
[`backend/README.md`](backend/README.md). Once they are in place: `backend\base-jetable\creer.ps1` once, then `backend\passe.ps1`, which needs 2,048 MB of
free memory. Do not lower this threshold.

## 4. The rules of the project

What the compiler enforces:

- each table says who reads, who writes and who deletes;
- a text always has a maximum size;
- a secret field never leaves in a response;
- a route that writes requires a logged-in user.

What everyone respects:

- no SQL query written by hand in a program: the compiler writes them;
- no dependency in the front, the website and the compiler;
- a test for each change: it fails without the change and passes with it;
- a check is never weakened to make a test pass;
- no secret, no personal data, no path from your machine in the repository;
- PowerShell scripts stay in pure ASCII;
- nobody pushes to `main`: one task, one branch, one reviewed pull request ([`CONTRIBUTING.md`](CONTRIBUTING.md)).

A security problem is reported privately: [`SECURITY.md`](SECURITY.md).

## 5. The protections in place

- Mandatory access rules, checked at compile time
- Access control by the database, row by row
- SQL queries written by the compiler only
- Secrets never returned in a response
- Passwords stored as hashes
- Protected sessions and cookies
- Request origin checks
- Strict input validation
- Limits on size, rate and time
- Route code isolated in a WebAssembly module
- File integrity check at startup
- Log without passwords or request contents
- Data displayed as text, never as markup
- Strict content security policy
- Very few dependencies
- Secret scanning in continuous integration

## 6. Tasks to pick up

- [ ] Connect the website to the backend, then open accounts and saved reviews.
- [ ] Serve over HTTPS and prepare a deployment.
- [ ] Make the backend scripts run on something other than Windows.
- [ ] Run PostgreSQL and the WebAssembly engine in continuous integration.
- [ ] Try several machines, not only several processes.
- [ ] Language: password change, sorting by date, optional fields.
- [ ] Language: migrations of an existing database.
- [ ] Try Firefox, Safari, a real phone and a screen reader.

Before you start, open a task that says which one you are taking.

## 7. Starting a session with a coding assistant

Clone the repository, open the assistant at its root (Claude Code, for example), and give it this text first:

```text
You are taking over an existing project. Before any change:
1. Read PASSATION.md, README.md and CONTRIBUTING.md, then the README of the folder concerned (backend, front or site).
2. Run the tests of that folder and give me the exact counts. If they fail, stop and say so.
3. Sum up in ten lines what you understood, and propose a plan for the task: <the chosen task>.
Wait for my agreement before coding.
Then: work on a branch, one subject only, a test first. Add no dependency, write no SQL by hand
in a program, remove or weaken no check. Push nothing without my agreement. At the end, run the tests again,
give the exact counts and say what you did not verify.
```
