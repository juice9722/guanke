# Classroom engineering conventions

This repository implements a single-developer Java classroom analysis course project.
Keep Java business logic and MVC in backend; Python owns vision and training. Android is Java.

- Use business names, small cohesive services, guard clauses and typed boundary DTOs.
- Comments explain intent, experimental assumptions, coordinate systems or necessary warnings;
  do not narrate syntax. Never add comments to meet a quota.
- Keep feedback, model predictions and synthetic test fixtures distinguishable.
- Missing models or unusable faces are unavailable/unknown, never fabricated predictions.
- Do not equate looking down with boredom. Track IDs are temporary, not student identities.
- Require transaction-safe idempotency, bounded uploads/work, deadlines and explicit failures.
- Keep credentials, classroom recordings and weights outside Git. No global environment changes.
- Run backend Maven verify and AI pytest/Ruff when the respective code changes. Record actual
  commands and results in docs/evidence; never invent measured coverage or accuracy.
- Keep UML, OpenAPI, database dictionary and LaTeX report aligned with behavior.
- Development is milestone-based, not week-based. Preserve requirement-to-test traceability.
- Keep the final product description in docs/report and docs/closeout-report. Record current
  verification in docs/evidence/acceptance, not dated increments in the product narrative.
  Document static structure and dynamic behavior separately from review and test execution.
- Derive test cases from requirements using equivalence classes, boundaries, decision/state
  tables and relevant branch/condition analysis; coverage totals do not replace test design.
- Freeze comparison protocols before runs; preserve controlled variables, raw results,
  failures and limitations. Planned experiments must never be reported as executed.
