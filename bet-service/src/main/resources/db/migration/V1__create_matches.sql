-- Match catalog built from match.events. Only bet-service uses bet_db.
-- The CHECK constraints repeat the domain rules (Match, MatchSnapshot) as a safety net.
CREATE TABLE matches (
    id          uuid PRIMARY KEY,
    home_team   varchar(100) NOT NULL,
    away_team   varchar(100) NOT NULL,
    kickoff_at  timestamptz  NOT NULL,
    status      varchar(16)  NOT NULL CHECK (status IN ('CREATED','STARTED','FINISHED')),
    result      varchar(1)   CHECK (result IN ('1','X','2')),
    updated_at  timestamptz  NOT NULL,
    CONSTRAINT result_only_when_finished CHECK ((status = 'FINISHED') = (result IS NOT NULL))
);

-- GET /matches: ORDER BY kickoff_at, id
CREATE INDEX matches_kickoff_idx ON matches (kickoff_at, id);
