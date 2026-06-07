# 2026-06-07 Fixed String Chunking Debug

## Symptom

Selecting the fixed string chunking strategy and writing to the vector store could return:

`chunkSeparator must not be blank when chunkingStrategy is FIXED_STRING`

The frontend also made the delimiter field hard to discover because it only appeared conditionally.

## Root Cause

`FIXED_STRING` required `chunkSeparator`, but the request path was brittle when the current frontend page did not send the new field. The strategy naming also made `FIXED_CHAR` and `FIXED_STRING` easy to confuse.

## Fix

- Backend now defaults `FIXED_STRING` to blank-line splitting (`\n\n`) when no separator is provided.
- Frontend labels now distinguish fixed-length character windows from string-delimiter splitting.
- The delimiter input is always visible and disabled unless the string-delimiter strategy is selected.

## Evidence

- `mvn -q test` passes.
- `npm run build` passes.
