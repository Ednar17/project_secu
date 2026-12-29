Version française : [README.fr.md](README.fr.md)

# project_secu

Three projects in a single repository, written without a framework:

- **`backend/`**: a language to describe the data, the access rules and the routes of a website, its compiler, and the server that runs the result
  on PostgreSQL. In Java.
- **`front/`**: Nervure, an interface core for the browser: signals, elements, transitions. In JavaScript, with no dependency.
- **`site/`**: Unisson, a website that gathers the ratings given to films and series, and shows how the common rating is computed. In JavaScript, with no dependency.

This is a prototype. It runs on the computer where you start it, and it is not ready for the Internet.

The code, the comments and the error messages are in French, like the other documents in the repository.

Documentation: open [`docs/index.html`](docs/index.html) in your browser. One tab for each project, in English and in French.

![A film page in Unisson](site/captures/fiche.png)

## How the three fit together

```
site/     the pages and a small catalogue server
  └─ front-maison/   a frozen copy of front/version-figee
backend/  the language
  └─ exemples/unisson/critiques.lg   the accounts and reviews of the website, in this language
       └─ compiled into: a PostgreSQL schema with its rules, a WebAssembly module, a manifest
            └─ run by hote/Serveur.java
```

The website uses the front, and one command runs all of it on the real backend, at a single address: browse the catalogue, open a title and read its AI
summary, sign up, write a review, sign out.

```
powershell -NoProfile -ExecutionPolicy Bypass -File site\essais-reels\lancer.ps1 -Site
```

Then open `http://127.0.0.1:8420/`. Enter or Ctrl-C stops everything. It needs the backend tools in `outils`, or `-Outils <folder>`. The database is
disposable: accounts and reviews are erased when it stops. The details are in [`site/essais-reels/LISEZMOI.md`](site/essais-reels/LISEZMOI.md).

The browser only talks to the backend server. That server serves the page and the accounts, and asks the small Node server, on the same machine, for the
catalogue. On its own, `node site/serveur/serveur.js` shows the catalogue without the accounts. The tests of `npm test` use a fake server written from
[`site/CONTRAT.md`](site/CONTRAT.md).

## Run and check

| Part | You need | Run | Check |
|---|---|---|---|
| Site | Node 18.15 or later | `node site/serveur/serveur.js`, then `http://127.0.0.1:8417/` | `cd site`, then `npm test` (1040 tests) |
| Front | Node 18 or later | `node front/outils/serveur.js --port 8451`, then `http://127.0.0.1:8451/exemple/index.html` | `cd front`, then `npm test` (523 tests) |
| Backend | Windows, a JDK 17 or later | `powershell -NoProfile -File backend\construire.ps1` | `powershell -NoProfile -File backend\tester.ps1` (509 tests and 36 checks) |

Nothing installs or downloads itself. The backend suites that need PostgreSQL or the WebAssembly engine are run separately:
[`backend/README.md`](backend/README.md) says what to put where.

Continuous integration runs the three check commands, reviews its own files and looks for secrets in the history. It runs neither the database,
nor the WebAssembly engine, nor the load test.

## Several servers on a single database

Several server processes can serve the same database: sessions, quotas and per-account login attempts are shared there. The load test
[`ChargeServeurs.java`](backend/hote/base/ChargeServeurs.java) starts three servers, stops one along the way, then compares the database with the responses received.
The results are in [`backend/docs/complexite.md`](backend/docs/complexite.md). Everything ran on a single machine, with a single database: neither several
machines nor a replicated database have been tried.

## Handover: what has been built

- **The language** (`backend/compilateur`). One file describes the tables, the access rules and the routes of a website. The compiler checks it, then writes
  the database schema, a WebAssembly module, a manifest, and a report in French for a person to read. Three examples: shared notes, a moderation program, and the
  program of the Unisson website.
- **The server** (`backend/hote`). It loads the module, serves its routes over HTTP and talks to PostgreSQL: accounts, sessions, paged reads, creations,
  edits, deletions. Several servers can share one database.
- **The front** (`front`). Nervure: signals, elements, lists, motion, page transitions, canvas drawings, with a porting guide
  and recipes.
- **The website** (`site`). Unisson: the catalogue taken from Wikidata, search, title pages, the rating scale explained, the comparison of two works, critical
  reception, and the accounts, open when the site runs on the backend.

To take the project over in your own session, with or without a coding assistant: [`PASSATION.md`](PASSATION.md).

## Security

The protections in place:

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

This reduces risks, without removing them all. To report a problem: [`SECURITY.md`](SECURITY.md).

## What remains to be done

- Keep accounts and reviews from one launch to the next: the database of the whole website is disposable.
- Serve over HTTPS and prepare a real deployment.
- Make the backend scripts run on something other than Windows.
- Run the database in continuous integration.
- Try several machines, not only several processes.
- Try Firefox, Safari, a real phone and a screen reader.

## Contributing

One task, one branch, one pull request. Nobody pushes to `main`. The details are in [`CONTRIBUTING.md`](CONTRIBUTING.md).

## Licences

The code is under the MIT licence ([`LICENCE`](LICENCE)). Not all the data is:

| Data | Source | Licence |
|---|---|---|
| The title records and their ratings (`site/donnees/echantillon/`) | [Wikidata](https://www.wikidata.org/) | CC0 |
| The excerpts on critical reception (`site/site/accueil-critique-donnees.js`) | [Wikipedia](https://fr.wikipedia.org/), articles and revisions cited in the file | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/deed.en), not MIT |
| The series ratings of a catalogue built at home (outside the repository) | [TVmaze](https://www.tvmaze.com/) | CC BY-SA 4.0 |

The details are in [`site/DONNEES.md`](site/DONNEES.md).

Project carried out with Claude Code (Anthropic).
