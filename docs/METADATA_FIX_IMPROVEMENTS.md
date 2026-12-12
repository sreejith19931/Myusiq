# Metadata fix: improvements to make next

The Janitor now has one action, "Fix metadata". It fills title, artist, album,
year, genre and cover art from the file's own tags, then the file and folder
names, then the online match. This list is what I would improve next, with the
reason for each. Nothing here is built yet.

## Matching accuracy

The online match is the weakest source: a wrong match writes a wrong title and
artist into the file. Add a per-field confidence score, not one score per
track, and leave a field empty when only a weak match would fill it. Reason: one
bad field is easy to correct, a whole wrong album is not.

## Album-level matching

Match the album once, then apply its artist, year, genre and cover to every
track in it. Reason: a 12-track album currently makes 12 online calls and can
get 12 different answers for the same album.

## Duplicate detection

Compare audio fingerprints, not just title and duration. Reason: the same song
ripped twice with different tags is not found today, and the user keeps two
copies.

## Cover art quality

Prefer the largest cover, check that it is square, and skip images under
500×500. Reason: a small cover looks blurred on the player and on the watch.

## Offline fallback

Keep a small local table of artist and album spellings, and read the folder
structure before any network call. Reason: a flight or a bad connection should
still fix the obvious cases.

## Speed on a large library

Read the tags of many files in one pass, cache the result, and skip files whose
tags did not change. Reason: a 5,000-track library currently opens every file
again on each scan.

## Undo

Keep the old bytes of a file until the user accepts the fix, not only the old
metadata. Reason: the current undo restores fields, but it cannot repair a file
that was damaged by another app.

## Per-field review

Let the user accept one field and reject another in the same row. Reason: a
correct title with a wrong genre is common, and today the row is all or
nothing.

## Remembered decisions

Remember a rejected match per track and per album, and stop proposing it.
Reason: the same wrong match comes back after every rescan.

## Track and disc numbers

Read the track number from the file name and the tag, and write it back.
Reason: albums sort in the wrong order without it.

## Compilation albums

Detect "Various Artists" albums and keep the per-track artist. Reason: a
compilation otherwise collapses to one artist.

## Genre vocabulary

Use one short list of genres and map everything onto it. Reason: the library
shows "Rock", "rock", "Rock/Pop" and "Alternative Rock" as four genres.

## Dry run

Show the full plan for the whole library before writing anything. Reason: a
bulk fix on 500 tracks should be reviewable in one screen.

## Crash-safe resume

Store the queue and the position, and continue after a crash or a restart.
Reason: a long fix that dies at track 300 should not start again at track 1.

## A log the user can read

Write one line per track: what changed, from which source, and what failed.
Reason: support questions about "why did it change my song" need an answer.
