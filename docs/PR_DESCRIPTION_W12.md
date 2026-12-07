# [W12] M3: arc42 + ADRs + ATAM-Light

Base: `m8-architecture-doc`. Head: `feature/m2-arc42-and-adrs`.

## Summary

This PR turns the Weeks 9 to 11 work into one Milestone 3 architecture document. It changes no production code: everything under `src/main` is identical to `35be887`, the `m7-quality` merge. What it adds is documentation, one fitness test class and one CI job.

- **Block A1:** [`docs/arc42/index.md`](docs/arc42/index.md) covers all 12 arc42 sections, every one filled.
  - Sections 4 to 6 carry the architecture: the solution strategy, C4 context and building blocks, and Mermaid sequence diagrams for nominal and degraded checkout.
  - Section 9 indexes every ADR.
- **Block A2:** [`docs/arc42/risks.md`](docs/arc42/risks.md) lists five live risks. Each says what worries us, why, its trigger and the plan. A reflection follows.
  - The solved Tomcat thread exhaustion is deliberately left out.
- **Block B:** [`docs/adr/`](docs/adr/README.md).
  - New ADR-0001 "Adopt Java 25 Spring Boot", recorded after the fact. Its costs were measured on 2026-12-07: about 300 MB idle memory and 8.4 to 9.0 s start-up.
  - New ADR-0009 "Transactional Outbox for Events" is Proposed and open: polling relay or Debezium CDC.
  - ADR-0005 to ADR-0008 are left unchanged (immutability). Every title has at most five words.
- **Block C:** [`docs/atam-walk.md`](docs/atam-walk.md) walks the Week 11 utility tree. It names six sensitivity points and three trade-offs with two mitigations each, then gives risk themes and the review note.
- **Block D:** [`docs/m3-architecture-document.md`](docs/m3-architecture-document.md) is the entry point.
  - It pins the code baseline `35be887` and the archive commit `5731c06`.
  - It gives the local running URLs and the reproduction steps.
  - It links arc42, the C4 views, the load-test evidence, the ADRs and the ATAM walk.
- **Fitness:** `M3DocumentationAndArchitectureFitnessTest` has 1 ArchUnit rule and 5 JUnit tests. `./mvnw verify` fails if:
  - the domain imports Spring, Resilience4j or JPA;
  - an M3 document is missing, too short, or still contains `TBD`, `TODO` or `FIXME`;
  - arc42 lacks one of its 12 sections, or section 9 misses an ADR;
  - an ADR has no Status or a title longer than five words;
  - the risks are not 3 to 5, or the ATAM walk does not have 3 trade-offs with 2 mitigations each.
- **CI:** a new "M3 documentation gate" job (Python, no JDK) runs before Full verify. The workflow now also runs for `m8-architecture-doc`.

## Reflection

1. **arc42 Reality vs Code:**
   - Writing sections 4 to 6 against the code exposed two defects that no earlier document mentions. `ResilientPaymentAdapter.deferPayment` stores a new random-UUID intent on every retry of a `PAYMENT_PENDING` order, and cancelling an order leaves its intent behind.
   - Together with the in-memory side-channel, this produced RISK-01, RISK-02 and the open ADR-0009.
2. **ADR Immutability:**
   - We left ADR-0005 to ADR-0008 untouched and recorded the missing Java decision as a new ADR-0001.
   - Naming at least two real costs forced us to measure them (297 to 302 MB idle, 8.4 to 9.0 s start-up) instead of copying numbers.
   - Checking the git history corrected our memory: we started on Java 21 and moved to 25 only in Week 10.
3. **ATAM-Light Discovery:**
   - Walking the (H, H) payment-outage leaf showed the bulkhead size (SP-1) is tuned for a warm JVM, and the intent key (SP-4) is per deferral, not per order.
   - The walk added a 250 USD deferral cap and a per-order idempotent intent token to the M3 plan.
4. **M3 Traceability:**
   - Pinning `35be887` and `5731c06`, `/swagger-ui.html` and the load-test evidence, plus a fitness test that fails the build on a placeholder, turned the documentation into an executable baseline.
   - We checked this by planting a `TBD` in `atam-walk.md`: the build failed with "docs/atam-walk.md still contains the placeholder 'TBD'".

**Peer Review Note:** Solo project, as in Weeks 9 to 11, so no second squad reviewed this. The 15-minute review was a structured self-review against the checklist in `docs/atam-walk.md` section 5. It verified that no placeholders remain, that every ADR names at least two operational costs, and that every trade-off has two mitigations. It produced the two code findings above, which are recorded in RISK-01.

## Verification

- `./mvnw clean verify` passes: 200 tests (194 before plus 6 new), 0 failures, no compiler warnings under `-Xlint:all`.
- The CI documentation gate script passes locally and finds 6 ADRs.
- `git diff 35be887 -- src/main pom.xml` is empty, so no production code changed.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
