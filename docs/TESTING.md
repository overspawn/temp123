# Test server: free test coins, and going live

## Giving test coins (test server only)

Test coins exist so the owners can try every game without depositing ETH. They are not linked to any
ETH address or deposit. They can only be given from the server's command line by someone logged in as root,
never from the game, `/bbadmin` or the API.

On the test server, once:
```
echo 'TEST_SERVER=1' >> /etc/blockbet/backend.env
```

Each time you give coins (example: 10,000 each to two players):
```
systemctl stop blockbet-backend
cd /opt/blockbet/backend && sudo -u blockbet env DB_PATH=/var/lib/blockbet/blockbet.db TEST_SERVER=1 node --experimental-sqlite scripts/testcoins.js 10000 Skilled detth
systemctl start blockbet-backend
```

Every grant is stored in the `test_grants` table and in the ledger with the reference `TEST-GRANT`, so the
ledger still adds up. Test coins are not deposits, so the daily reward (which needs a real deposit) stays locked.

## Safety lock

If the database contains any test grant, the backend refuses to start unless `TEST_SERVER=1` is set.
So a test database can't quietly become the live one.

## Going live

1. Remove the `TEST_SERVER=1` line from `/etc/blockbet/backend.env`.
2. Start from a fresh database. Keep the test one as a file, in case you want to look at it:
   ```
   systemctl stop blockbet-mc blockbet-backend
   mkdir -p /var/lib/blockbet/test-db && mv /var/lib/blockbet/blockbet.db* /var/lib/blockbet/test-db/
   systemctl start blockbet-backend blockbet-mc
   ```
   The backend creates a new, empty database on start.
3. Turn the whitelist off when you're ready (`whitelist off` in `mc-console`).

Deposit addresses are numbered by player, so in the fresh database the first player gets address #1 again.
Before going live, sweep any real ETH sent to test addresses, and tell testers never to send to an old address.
