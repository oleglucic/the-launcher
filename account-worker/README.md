# setl account: the server

Keeps one locked setup per person, so that their own TVs can have the same one. **Not deployed yet.**

**What it knows:** a random address, a hash of the proof, a setup it can't open, and the day it was last asked for. No name, e-mail, password or IP address. The key is made on the TVs and never sent.

**What it does:** saves only if nobody else saved meanwhile, gives out a joining code once within ten minutes, moves a setup to a new id when a TV is removed, and deletes what nobody has asked for in a year.

## Tests
`node --test` in this folder (Node 24 or newer). Nothing to install, nothing goes online.

## Deploying (needs Oleg's yes)
```
npx wrangler d1 create setl-account        # put the id it prints in wrangler.toml
npx wrangler d1 execute setl-account --remote --file schema.sql
npx wrangler deploy
```
Then the address goes in the GitHub secret `ACCOUNT_URL`. Without it the app has no account feature at all.

## Good to know
- Free plan: every save is one write, every look at most one a day. Above the daily limit of D1 saving fails until the next day, and the TVs try again by themselves
- The rate limits count roughly and per place. Safety doesn't depend on them: a code has 32^8 possibilities, lives ten minutes and works once
- Request logs and traces are off on purpose, they would hold IP addresses. Our own log lines hold only the kind of error
