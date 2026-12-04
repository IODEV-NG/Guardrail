"""Background worker package (ARQ).

The API process never runs the sweep: a slow query must not affect request
latency, and a worker crash must not take the API down. M6 adds one module,
:mod:`app.workers.jobs`.
"""
