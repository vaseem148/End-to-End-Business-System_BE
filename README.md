# Mizan API

**Every document posts itself to one ledger, and the database refuses whatever would tip the scales.** Mizan (ميزان, Arabic
for "scales"; ميزان المراجعة is the trial balance) runs a trading company in the UAE from the quotation to the VAT return:
sales, purchasing, stock, accounts and payroll in one system.

This repository is the backend: Java 25, Spring Boot 4, PostgreSQL 16.
Web app (Angular): **[End-to-End-Business-System_FE](https://github.com/vaseem148/End-to-End-Business-System_FE)**

[![An invoice, the way it came and what it posted](https://raw.githubusercontent.com/vaseem148/End-to-End-Business-System_FE/main/docs/screenshots/03-invoice.webp)](https://github.com/vaseem148/End-to-End-Business-System_FE)

> The demo company "Paper Palace Building Supplies" is made up, and so are its people, customers and numbers. Its six
> months of business were not written into the tables: they were done, by the same services that the screens call, with a
> clock that runs faster.

## Contents

[What it does](#what-it-does) · [The difficult part](#the-difficult-part) · [Measured](#measured) ·
[Architecture](#architecture) · [Quick start](#quick-start) · [Tests](#tests) · [Security](#security) ·
[Deploy](#deploy) · [Limits](#limits)

## What it does

- **Order to cash:** quotation, order (holds the stock), delivery in parts, tax invoice, receipts for one or several
  invoices, credit notes.
- **Procure to pay:** purchase orders that need a second person above the limit of a role, goods receipts in parts, and
  bills that are compared with order and receipt. A difference holds the bill until somebody accepts it with a reason.
- **Stock** in several warehouses at moving average cost: transfers, counts, suggested orders.
- **Accounts:** chart of accounts, journal, trial balance, profit and loss, balance sheet, open items by age, closing of
  months, and a VAT return in the layout of the Federal Tax Authority.
- **People:** payroll with provision for end-of-service gratuity, and a salary file in the style of the Wage Protection System.
- **Electronic invoice** as UBL 2.1 in the style of PINT AE, with a list of what a receiver would miss.
- **Audit log:** who changed what, before and after, written by the database.

## The difficult part

In small companies sales, stock and accounts live in three programs that disagree. One program can disagree with itself as
well: two orders take the same last piece, an average cost loses a fils, a number is skipped after an error, somebody
corrects an old entry. Checks in the services are not enough, because the next service forgets them. So these rules live in
[the schema](src/main/resources/db/migration/V1__schema.sql), and the services only explain them in better words.

| Rule | How it is kept |
| --- | --- |
| Every entry balances | Deferred constraint trigger, checked at commit |
| History does not change | Triggers refuse `UPDATE`, `DELETE` and `TRUNCATE` on entries, moves and the audit log, and lines added to an entry later. A correction is a reversal |
| A closed month stays closed | Posting takes a shared lock on the month, closing an exclusive one, so nothing slips in between |
| Stock is never negative or promised twice | `CHECK (on_hand >= 0)` and `CHECK (reserved <= on_hand)` on a table that only triggers write |
| The warehouse is worth what the ledger says | For each entry, the value that moved has to equal what was posted to the inventory account |
| Numbers have no gaps | The number is taken by a trigger, in the same transaction as the document |
| Whoever creates an order does not approve it | `CHECK (approved_by <> created_by)` |

Three decisions follow from them:

- **Stock is pieces and total value, never an average price.** An issue takes its share, and the last piece takes the rest
  ([`MovingAverage`](src/main/java/app/mizan/stock/MovingAverage.java)). Money is a `long` in fils, with one rounding rule in
  one class.
- **The preview is the posting.** While somebody types, the web app shows which accounts will move. For that the real command
  runs and is rolled back ([`DryRun`](src/main/java/app/mizan/shared/DryRun.java)), so a second copy of the rules cannot
  drift away from the first.
- **Locks are taken in one order,** by product, so orders with the same goods wait for each other and never block each
  other.

## Measured

On a laptop with Windows 11, with PostgreSQL 16 on the same machine. The first three rows are part of the test suite.

| | Result |
| --- | --- |
| 40 people confirm an order for the last 10 pieces in the same moment | 10 confirmed, 30 told how many are free |
| 60 entries at once, every third one rolled back | 40 numbers, no gap |
| 6 random sequences of 150 actions over HTTP: part deliveries, wrong bills, returns, counts, cancellations | after each, all 9 pairs of documents and ledger agree to the fils |
| The demo company | 2,130 documents and 1,339 journal entries, built in 32 s |
| Answer with this data | dashboard 94 ms, a document 39 ms, trial balance 25 ms, once warm |
| Start | 8.4 s with the AOT cache of the Dockerfile, 18 s without |
| Memory with the limits of the Dockerfile | 410 MB after the start, 474 MB at most while the demo is built |

## Architecture

```mermaid
flowchart LR
  WEB["Web app"] --> SALES["sales"] & BUY["purchasing"] & PEOPLE["people"] & TAX["tax"]
  WEB --> INSIGHT["insight<br/>lists, reports, dashboard, audit"]
  SALES --> STOCK["stock"]
  BUY --> STOCK
  SALES & BUY & PEOPLE & STOCK --> LEDGER["ledger<br/>entries, accounts, months"]
  LEDGER --> PG[("PostgreSQL<br/>rules as constraints and triggers")]
  INSIGHT -- "reads only" --> PG
```

One deployable, eleven modules. [Spring Modulith](https://spring.io/projects/spring-modulith) fails the build when a module
reaches into another one or when two depend on each other. Commands use JPA, reports use SQL.

| Concern | Choice |
| --- | --- |
| Web | Spring MVC on virtual threads, OpenAPI from springdoc, errors as RFC 9457 with stable codes |
| Data | PostgreSQL 16, Flyway, Spring Data JPA for documents, `JdbcClient` for reports |
| Sign-in | Argon2id, 15 minute access tokens, rotating refresh cookie |
| Quality | JUnit 6, jqwik, embedded PostgreSQL, Spotless |

## Quick start

Needs Java 25 and nothing else. PostgreSQL is unpacked by the development server and keeps its data in `.pgdata`, port 55312.

```bash
sh mvnw spring-boot:test-run
```

It listens on http://localhost:4012 and builds the demo company in the background; `/api/health` shows the progress.
Documentation of the API: http://localhost:4012/api/docs. People: `owner@`, `accountant@`, `sales@`, `buyer@` and
`warehouse@mizan.demo`, password `Demo@123`. For a fresh company, stop the server and delete `.pgdata`.

With a PostgreSQL of your own, set the variables in [`.env.example`](.env.example) and run `java -jar target/mizan-api.jar`.

## Tests

```bash
sh mvnw verify                 # brings its own PostgreSQL
TEST_DATABASE_URL=postgresql://user:password@localhost:5432/empty sh mvnw verify
sh mvnw spotless:apply         # format
```

77 tests, about 90 seconds, against a real PostgreSQL. Among them:

- the rules above attacked with plain SQL, past all services
- parallel requests on real connections: last pieces, double invoices, double receipts, the same bill from two desks
- jqwik: credit notes in parts give back exactly the invoice, stock never loses a fils
- every role against 45 addresses, with a request that would be valid
- the electronic invoice against the official schemas of UBL 2.1
- a stolen refresh token, two tabs that refresh together, a demo that must not touch real books

## Security

- The access token lives 15 minutes in the memory of the page. The refresh token is an httpOnly cookie, stored as a hash and
  replaced at each use. A used one still works for 30 seconds, for tabs that wake up together. After that it ends the
  session for the thief and the owner.
- Ten wrong passwords in five minutes close an account for that address for a while.
- Roles are checked at every address, and again for each document. What a role may not see is refused, and is
  not in its lists and searches either.
- The demo refuses to be built in a database that has people from outside the demo.

## Deploy

[`render.yaml`](render.yaml) is a blueprint for a free web service in Frankfurt, with a free PostgreSQL at
[Neon](https://neon.tech). Set `DATABASE_URL` to the direct address, not the one of the pooler. A tenth of a processor is slow
at building the demo, so fill the database from your own machine first:

```bash
sh mvnw package
DATABASE_URL=postgresql://… MIZAN_DEMO_REBUILD=true java -jar target/mizan-api.jar   # builds it and exits
```

The same command brings an old demo up to today. [`Dockerfile`](Dockerfile) runs as a normal user and is made for 512 MB.

## Limits

- **Not tried yet:** there was no Docker on the machine where this was written. The steps of the Dockerfile were run by hand
  on Windows, the image was not built. The Render blueprint has not been used either.
- **Not connected to anybody.** VAT return, salary file and electronic invoice are laid out like the real ones and are sent
  nowhere. No accredited service provider has validated the invoice, and no bank the salary file.
- **One company, one currency, one VAT rate** besides the zero rate for exports. No reverse charge and no VAT on expenses that
  are written by hand.
- **There is no screen to set up a real company.** Company, warehouses and people come from the demo.
- The limiter for sign-ins lives in memory and counts by address. Behind a proxy that hides the visitors they share one count.
- The demo stands still after it was built. Weeks later everything in it looks late, until it is built again.

## License

[MIT](LICENSE)
