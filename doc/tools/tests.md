# Tests

Run the full suite with JDK 17 and a compatible copy of FTL's `ftl.dat`:

```sh
XFTL_DATAFILE=/path/to/ftl.dat ./gradlew test
```

Or use `make test`, which reads `ftl.dat` from the repository root or from
`XFTL_DATAFILE`. Focus a run on one test class with:

```sh
./gradlew test --tests 'xyz.znix.xftl.coop.server.CoopServerTest'
```

Most tests use the isolated test kit in `src/test/resources/test_assets`.
Integration tests that parse real FTL content require `ftl.dat`. Gradle
writes XML results under `build/test-results/test/` and an HTML report under
`build/reports/tests/test/`; use those reports for the current test totals
and failures.
