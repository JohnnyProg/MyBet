„BetStream”, system zakładów sportowych oparty na zdarzeniach

1. Co robi (z perspektywy użytkownika)

 - Przegląda mecze i aktualne kursy, które zmieniają się na żywo.
 - Wpłaca środki na wirtualny portfel.
 - Stawia zakład po kursie, który widzi. Jeśli kurs w międzyczasie się zmienił, dostaje informację.
 - Po zakończeniu meczu zakład rozlicza się automatycznie, a wygrana trafia na saldo.
 - Sprawdza historię swoich zakładów i saldo.

Właściwy cel projektu to jednak pokazanie, że umiesz zbudować rozproszony system, który nie gubi pieniędzy: przy awarii Kafki, podwójnym kliknięciu, restarcie serwisu czy zmianie kursu.

2. Elementy

┌───────────────────────────────────┬───────────────────────────────────────────────────────────────────────────────────────────────────────────────┐
│ Element                           │ Rola                                                                                                          │
├───────────────────────────────────┼───────────────────────────────────────────────────────────────────────────────────────────────────────────────┤
│ odds-feed                         │ Symulator dostawcy danych. Tworzy mecze, co kilka sekund zmienia kursy, startuje i kończy mecze, losuje wynik │
├───────────────────────────────────┼───────────────────────────────────────────────────────────────────────────────────────────────────────────────┤
│ bet-service                       │ Publiczne API: mecze, kursy, stawianie i historia zakładów. Właściciel tabeli zakładów                        │
├───────────────────────────────────┼───────────────────────────────────────────────────────────────────────────────────────────────────────────────┤
│ wallet-service                    │ Saldo, wpłaty, blokada środków pod zakład, wypłata wygranej. Właściciel pieniędzy                             │
├───────────────────────────────────┼───────────────────────────────────────────────────────────────────────────────────────────────────────────────┤
│ settlement-service                │ Po zakończeniu meczu rozlicza zakłady i liczy wygrane                                                         │
├───────────────────────────────────┼───────────────────────────────────────────────────────────────────────────────────────────────────────────────┤
│ Kafka (KRaft, bez ZooKeepera)     │ Komunikacja między serwisami                                                                                  │
├───────────────────────────────────┼───────────────────────────────────────────────────────────────────────────────────────────────────────────────┤
│ PostgreSQL                        │ Osobna baza (lub schemat) na każdy serwis. Nie współdzielimy tabel                                            │
├───────────────────────────────────┼───────────────────────────────────────────────────────────────────────────────────────────────────────────────┤
│ Redis                             │ Cache kursów, klucze idempotencji, rate limiting, ranking zwycięzców                                          │
├───────────────────────────────────┼───────────────────────────────────────────────────────────────────────────────────────────────────────────────┤
│ Observability                     │ OpenTelemetry Collector, Tempo (trace'y), Prometheus (metryki), Grafana (dashboard), opcjonalnie Loki (logi)  │
├───────────────────────────────────┼───────────────────────────────────────────────────────────────────────────────────────────────────────────────┤
│ Kafka UI                          │ Podgląd topiców w trakcie demo                                                                                │
└───────────────────────────────────┴───────────────────────────────────────────────────────────────────────────────────────────────────────────────┘

Całość uruchamia jedno polecenie docker compose up.

3. Topiki Kafki

┌───────────────────────────────────────────────────┬───────────────────────┬─────────────────┬─────────┐
│ Topic                                             │ Producent             │ Konsumenci      │ Klucz   │
├───────────────────────────────────────────────────┼───────────────────────┼─────────────────┼─────────┤
│  match.events  (CREATED / STARTED / FINISHED)     │ odds-feed             │ bet, settlement │ matchId │
├───────────────────────────────────────────────────┼───────────────────────┼─────────────────┼─────────┤
│  odds.updated                                     │ odds-feed             │ bet             │ matchId │
├───────────────────────────────────────────────────┼───────────────────────┼─────────────────┼─────────┤
│  bet.placed                                       │ bet (przez outbox)    │ wallet          │ betId   │
├───────────────────────────────────────────────────┼───────────────────────┼─────────────────┼─────────┤
│  wallet.funds-reserved  /  wallet.funds-rejected  │ wallet (przez outbox) │ bet             │ betId   │
├───────────────────────────────────────────────────┼───────────────────────┼─────────────────┼─────────┤
│  bet.accepted                                     │ bet                   │ settlement      │ matchId │
├───────────────────────────────────────────────────┼───────────────────────┼─────────────────┼─────────┤
│  bet.settled                                      │ settlement            │ wallet, bet     │ betId   │
├───────────────────────────────────────────────────┼───────────────────────┼─────────────────┼─────────┤
│  *.DLT                                            │ Spring Kafka          │ ręczna analiza  │ –       │
└───────────────────────────────────────────────────┴───────────────────────┴─────────────────┴─────────┘

Klucz matchId gwarantuje, że eventy dotyczące jednego meczu trafiają w kolejności do tej samej partycji. Na rozmowie warto to wyjaśnić.

4. Główne przepływy

A. Zmiana kursów

 1. odds-feed wysyła odds.updated {matchId, market: 1X2, odds: {1: 2.10, X: 3.40, 2: 3.00}, version: 17}.
 2. bet-service zapisuje kursy w Redis pod kluczem odds:{matchId} razem z numerem wersji.
 3. Eventy przychodzące poza kolejnością (wersja niższa niż zapisana) są ignorowane.
 4. GET /matches/{id}/odds czyta kursy z Redisa, bez zapytań do bazy.

B. Postawienie zakładu (saga choreograficzna)

 1. Klient wysyła POST /bets z nagłówkiem Idempotency-Key: uuid i treścią {matchId, selection: "1", stake: 50, expectedOdds: 2.10}.
 2. Rate limit w Redis: maksymalnie N zakładów na sekundę na użytkownika, potem odpowiedź 429.
 3. Idempotencja: SETNX idem:{key}. Powtórzony request zwraca ten sam wynik i nie tworzy drugiego zakładu.
 4. Walidacja: mecz nie jest zakończony, a kurs w Redisie równa się expectedOdds. Jeśli nie, odpowiedź 409 z nowym kursem.
 5. Zapis w jednej transakcji: zakład ze statusem PENDING oraz rekord w tabeli outbox (bet.placed). Odpowiedź 202 Accepted z betId.
 6. Outbox relay (scheduler) publikuje zaległe rekordy do Kafki i oznacza je jako wysłane.
 7. wallet-service konsumuje bet.placed i sprawdza, czy jest saldo.
  - Jeśli tak: blokuje środki (available minus stake, reserved plus stake) i przez outbox wysyła funds-reserved.
  - Jeśli nie: wysyła funds-rejected.
 8. bet-service zmienia status na ACCEPTED lub REJECTED i publikuje bet.accepted.
 9. Klient odpytuje GET /bets/{id} albo słucha strumienia SSE.

C. Rozliczenie

 1. odds-feed wysyła match.events FINISHED {matchId, result: "1"}.
 2. bet-service zamyka przyjmowanie zakładów na ten mecz.
 3. settlement-service ma własną projekcję zaakceptowanych zakładów, zbudowaną z bet.accepted. Bierze wszystkie zakłady meczu i liczy wynik: WON (payout = stake × odds) albo LOST.
 4. Dla każdego zakładu publikuje bet.settled.
 5. wallet-service przy wygranej zwalnia blokadę i dopisuje wypłatę, a przy przegranej zdejmuje zablokowaną kwotę.
 6. bet-service aktualizuje status, a Redis aktualizuje ranking (ZINCRBY leaderboard).

D. Wpłata

POST /wallets/{userId}/deposits, również z kluczem idempotencji. To zwykły REST do wallet-service.

5. Odporność na błędy (najważniejsza część na rozmowie)

┌────────────────────────────────────────────────────┬──────────────────────────────────────────────────────────────────────────────────────────┐
│ Problem                                            │ Rozwiązanie                                                                              │
├────────────────────────────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────┤
│ Zapis w bazie się udał, a wysyłka do Kafki nie     │ Transactional outbox                                                                     │
├────────────────────────────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────┤
│ Ten sam event dostarczony dwa razy (at-least-once) │ Idempotentny consumer: tabela  processed_events(eventId)  w tej samej transakcji         │
├────────────────────────────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────┤
│ Podwójne kliknięcie lub retry klienta              │  Idempotency-Key  w Redis                                                                │
├────────────────────────────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────┤
│ Dwie równoległe operacje na tym samym portfelu     │ Optimistic locking ( @Version ) z retry                                                  │
├────────────────────────────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────┤
│ Event, którego nie da się przetworzyć              │ Retry z backoffem, potem DLT                                                             │
├────────────────────────────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────┤
│ Kurs zmienił się w trakcie stawiania zakładu       │ Porównanie  expectedOdds  i wersji, odpowiedź 409                                        │
├────────────────────────────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────┤
│ Padł Redis                                         │ Fallback na ostatni kurs w Postgresie albo odrzucanie zakładów. Opisz ten wybór w README │
├────────────────────────────────────────────────────┼──────────────────────────────────────────────────────────────────────────────────────────┤
│ Saldo nie może zejść poniżej zera                  │  CHECK (available >= 0)  w bazie                                                         │
└────────────────────────────────────────────────────┴──────────────────────────────────────────────────────────────────────────────────────────┘

6. Model danych (w skrócie)

 - bet-db
  - bets: id, user_id, match_id, selection, stake, odds, status, created_at, version
  - outbox
  - processed_events
  - matches
 - wallet-db
  - wallets: user_id, available, reserved, version
  - transactions: id, wallet_id, type, amount, bet_id (rejestr księgowy)
  - outbox
  - processed_events
 - settlement-db
  - accepted_bets (projekcja)
  - settlements
  - processed_events

7. Endpointy

┌────────┬────────────────────────────────────────────────────────┐
│ Metoda │ Ścieżka                                                │
├────────┼────────────────────────────────────────────────────────┤
│ GET    │  /matches ,  /matches/{id}/odds                        │
├────────┼────────────────────────────────────────────────────────┤
│ POST   │  /bets                                                 │
├────────┼────────────────────────────────────────────────────────┤
│ GET    │  /bets/{id} ,  /users/{id}/bets ,  /bets/stream  (SSE) │
├────────┼────────────────────────────────────────────────────────┤
│ POST   │  /wallets/{userId}/deposits                            │
├────────┼────────────────────────────────────────────────────────┤
│ GET    │  /wallets/{userId}                                     │
├────────┼────────────────────────────────────────────────────────┤
│ GET    │  /leaderboard                                          │
└────────┴────────────────────────────────────────────────────────┘

Dokumentacja w Swagger/OpenAPI. Autoryzacja jest uproszczona: nagłówek X-User-Id albo prosty JWT, bo nie ona jest tu celem.

8. Jakość i demo

 - Testy:
  - jednostkowe (JUnit 5, Mockito) dla logiki rozliczeń i kursów;
  - integracyjne z Testcontainers (Kafka, Postgres, Redis);
  - test „duplikat eventu nie podwaja wypłaty”;
  - test „restart Kafki nie gubi zakładu”.
 - Struktura: architektura heksagonalna wewnątrz serwisu (domain, application, adapters) i moduł common-events z kontraktami eventów.
 - Observability:
  - trace jednego zakładu przez wszystkie serwisy w Tempo;
  - dashboard w Grafanie: zakłady/s, lag consumerów, odrzucenia, DLT.
 - k6: test obciążeniowy z wynikiem w README.
 - CI: GitHub Actions (build + testy) z badge.
 - README: diagram w Mermaid (architektura i sekwencja zakładu), sekcja „Design decisions”, instrukcja uruchomienia i zrzuty ekranu.
 - Pod projekt AI (później): endpoint /chaos, który wywołuje opóźnienie bazy, zatrzymuje consumera albo podsyła błędne kursy.

9. Kolejność budowy (każdy etap działa i nadaje się do commita)

 1. Szkielet: multi-moduł Gradle/Maven, docker-compose (Kafka, Postgres, Redis, Kafka UI), CI.
 2. odds-feed i bet-service: mecze, kursy w Redis, GET kursów.
 3. Stawianie zakładów: idempotencja, rate limit, outbox.
 4. wallet-service i saga rezerwacji środków.
 5. settlement-service i wypłaty.
 6. Odporność: processed_events, DLT, optimistic locking, testy Testcontainers.
 7. Observability: OTel, Tempo, Grafana.
 8. k6 i dopracowanie README. Opcjonalnie prosty frontend w React.
