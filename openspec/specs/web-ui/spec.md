# web-ui Specification

## Purpose

A small browser UI for playing with BetStream and watching how it works inside. The Client view lets a user deposit, bet and follow their bets live. The Admin / X-Ray view shows wallets, ledgers, outbox records and the live bet status stream.

## Requirements

### Requirement: Single-origin API access
The UI SHALL be served from one origin that also serves the backend APIs. Requests to `/api/bet/<path>` SHALL reach bet-service at `/<path>`, and requests to `/api/wallet/<path>` SHALL reach wallet-service at `/<path>`, with method, headers, body and query string passed through unchanged. The UI SHALL call the backends only through these prefixes.

#### Scenario: Bet API through the proxy
- **GIVEN** the full Compose stack is running
- **WHEN** a client calls `GET /api/bet/matches` on the frontend origin
- **THEN** the response is the same JSON as bet-service's `GET /matches`

#### Scenario: Wallet API through the proxy
- **GIVEN** the full Compose stack is running
- **WHEN** a client calls `GET /api/wallet/wallets/{userId}` on the frontend origin
- **THEN** the response has the same status and body as wallet-service's `GET /wallets/{userId}`

### Requirement: Live stream passes through unbuffered
`GET /api/bet/bets/stream` SHALL be proxied as a Server-Sent Events stream. Each event SHALL reach the browser as soon as bet-service sends it, without being buffered. The connection SHALL stay open for at least as long as bet-service keeps it open.

#### Scenario: Event delivered promptly
- **GIVEN** a browser is connected to `/api/bet/bets/stream`
- **WHEN** a bet changes status
- **THEN** the browser receives the `bet-status` event within 2 seconds

#### Scenario: Idle stream stays open
- **GIVEN** a browser is connected to `/api/bet/bets/stream` and no bet changes for 5 minutes
- **THEN** the connection is still open and later events are still delivered

### Requirement: Views are addressable
The UI SHALL serve the Client view at `/` and the Admin view at `/admin`. Loading either URL directly, including after a browser refresh, SHALL show that view. Each view SHALL link to the other.

#### Scenario: Direct load of the admin view
- **WHEN** a browser opens `/admin` directly
- **THEN** the Admin view is shown, not a 404

### Requirement: Client user selection
The Client view SHALL let the person create a new user, which gets a randomly generated UUID, or switch to a user created earlier in the same browser. The list of users and the current user SHALL survive a page reload. Every Client action SHALL act as the current user.

#### Scenario: New user
- **WHEN** the person creates a new user
- **THEN** a new UUID becomes the current user and is added to the list of users

#### Scenario: Reload keeps the user
- **GIVEN** user U is the current user
- **WHEN** the page is reloaded
- **THEN** U is still the current user

### Requirement: Client wallet and deposit
The Client view SHALL show the current user's available and reserved balances. It SHALL let the person deposit a positive amount, sending a fresh `Idempotency-Key` with each deposit. A user who has no wallet yet SHALL be shown as having no wallet, with the deposit form available, and not as an error.

#### Scenario: Deposit updates the balance
- **GIVEN** the current user has available 0.00
- **WHEN** the person deposits 100
- **THEN** the view shows available 100.00 without a page reload

#### Scenario: No wallet yet
- **GIVEN** a newly created user
- **WHEN** the Client view loads their wallet and gets HTTP 404
- **THEN** it shows that the user has no wallet yet and offers the deposit form

### Requirement: Matches with live odds
The Client view SHALL list the matches in the catalog with their teams, status and result. For each match that is not finished, it SHALL show the current 1, X and 2 prices, refreshed at least every 3 seconds without user action.

#### Scenario: Odds change on screen
- **GIVEN** a match whose odds are updated by odds-feed
- **WHEN** at most 3 seconds have passed since the update
- **THEN** the view shows the new prices

#### Scenario: Finished match
- **WHEN** a match is FINISHED
- **THEN** its result is shown and no bet can be placed on it

### Requirement: Placing a bet
The Client view SHALL let the person pick a selection of a match and enter a stake, and then place the bet at the displayed price as `expectedOdds`, with a fresh `Idempotency-Key` per attempt. Each error response SHALL be shown as a readable message: 409 `ODDS_CHANGED` with the new price and an option to bet again at it, 409 `MATCH_FINISHED`, 429 and 503.

#### Scenario: Bet placed
- **WHEN** the person places a bet of 10 on selection "1" at 2.10
- **THEN** the bet appears in the person's bets as PENDING

#### Scenario: Odds changed
- **GIVEN** the price moved from 2.10 to 2.25 after it was shown
- **WHEN** the person places the bet at 2.10
- **THEN** the view says the odds changed, shows 2.25, and lets the person place the bet at 2.25

#### Scenario: Rate limited
- **WHEN** bet-service answers 429
- **THEN** the view says too many bets were placed and nothing is added to the bet list

### Requirement: Client bets update live
The Client view SHALL show the current user's bets, newest first, with selection, stake, odds, status, rejection reason and payout where present. It SHALL load them on open and then apply the `bet-status` events of that user's stream, so status changes appear without a reload. After a reconnect it SHALL reload the list so that no change is missed.

#### Scenario: Bet goes from PENDING to ACCEPTED
- **GIVEN** the current user placed a bet that is PENDING
- **WHEN** the wallet reserves the stake
- **THEN** the bet is shown as ACCEPTED without a page reload, and the shown reserved balance includes the stake within 3 seconds

#### Scenario: Bet settled
- **WHEN** an accepted bet of the current user is settled WON with payout 21.00
- **THEN** the bet is shown as WON with payout 21.00

### Requirement: Leaderboard shown
The Client view SHALL show the leaderboard from `GET /leaderboard` (rank, user, total winnings), refreshed at least every 10 seconds. The current user's entry SHALL be highlighted.

#### Scenario: Winner appears
- **WHEN** a bet of the current user is settled WON
- **THEN** within 10 seconds the leaderboard shows the user with their total winnings, highlighted

### Requirement: Admin wallets overview
The Admin view SHALL list all wallets with user id, available and reserved, refreshed at least every 5 seconds. Selecting a wallet SHALL show that user's ledger entries (type, amount, bet id, time; newest first) and that user's bets.

#### Scenario: Inspect a user's ledger
- **GIVEN** user U deposited 100 and placed an accepted bet of 10
- **WHEN** the admin selects U's wallet
- **THEN** the ledger shows a `RESERVE` entry of 10.00 with the bet id, above a `DEPOSIT` entry of 100.00

### Requirement: Admin outbox inspection
The Admin view SHALL show the most recent outbox records of bet-service and wallet-service side by side: topic, message key, status, created and sent times. Each record's payload SHALL be viewable. The records SHALL be refreshed at least every 3 seconds, and PENDING records SHALL be visually distinct from SENT ones.

#### Scenario: Record becomes SENT
- **WHEN** a bet is placed
- **THEN** a `bet.placed` record appears in the bet-service outbox panel and is shown as SENT once the relay publishes it

#### Scenario: Relay disabled
- **GIVEN** bet-service runs with the outbox relay disabled
- **WHEN** a bet is placed
- **THEN** its `bet.placed` record stays shown as PENDING

### Requirement: Admin live event log
The Admin view SHALL subscribe to the bet status stream for all users. It SHALL show each received `bet-status` event in a log, newest first: arrival time, bet id, user id and status. The log SHALL keep at most the latest 200 events. It SHALL show whether the stream is connected.

#### Scenario: Saga visible in the log
- **WHEN** any user places a bet that the wallet accepts
- **THEN** the log shows a PENDING event followed by an ACCEPTED event for that bet id

#### Scenario: Backend down
- **GIVEN** bet-service is stopped
- **THEN** the Admin view shows the stream as disconnected and reconnects by itself when bet-service is back

### Requirement: Frontend builds reproducibly
The frontend source SHALL build into static files with one command, with type checking, and the build SHALL fail on type errors. A container image SHALL be buildable from the source alone, with no files pre-built on the host.

#### Scenario: Clean build
- **WHEN** a developer runs `npm ci && npm run build` in `frontend/`
- **THEN** the command exits with status 0 and writes the static site to `frontend/dist`
