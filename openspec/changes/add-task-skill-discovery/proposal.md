## Why

People describe outcomes in Chinese or English while marketplace metadata may use a different language or vocabulary. Today each DSH model decides how to turn a task into keyword searches. Web and CLI users cannot reproduce that decision with the same registry identity. [Issue #1083](https://github.com/iflytek/skillhub/issues/1083)

## What Changes

- Accept a complete task at an authenticated, rate-limited registry endpoint and return ordered, explainable, installable skill versions.
- Let users continue the same task search through a bounded candidate window. Keep the candidate window, per-request model budget and displayed page size independent.
- Add explicit discovery actions in the market, DSH conversations and CLI. Reuse existing detail, selection and installation flows.
- Measure original-task search and the current DSH rewrite separately against frozen labels. Gate release on four independent language directions and permission checks. Add an optional semantic recall path if lexical retrieval misses the gate.

## Capabilities

### New Capabilities

- `task-skill-discovery` covers authenticated task retrieval, result presentation and the release evaluation.

### Modified Capabilities

## Impact

Affects the search and app modules, route and token policy, OpenAPI and generated web types, the market page, DSH host/client/history, and the CLI client and command. Selecting vector mode also affects indexing, deployment configuration and the data sent to the configured model. Ordinary search and existing installs retain their contracts.

## Extension for workflows and model administration

A single long query can bury a required action. Let the reader choose direct search, automatic planning or an explicit list of tasks. Let super administrators maintain independent inference providers on the home page.

## Reuse across workflow steps

Show a pinned skill once, retain evidence for every supported action and give readers both a best-fit assignment and a smallest set of skills to install. Derive both from the same selection call.

## Visible progress for long searches

Give readers the generated subtasks as soon as planning completes. Increase the default per-call LLM timeout to 60 seconds and preserve explicit administrator settings.

## Structured discovery and market filters

Allow callers to constrain recall with platform categories, specific capabilities, raw readiness, platform coverage, two methodology axes and five quality dimensions. Return a stable, version-pinned discovery representation for every client.
