# Engine patch

The app's calculations live in [whoop-rs](https://github.com/tanarchytan/whoop-rs) (PolyForm Noncommercial
1.0.0). `personal-fit.patch` adds, on top of commit `69eebfc`, the opt-in fit of recovery, strain and calories
to the wearer's imported WHOOP export, a cleanup of detected sleep, and a re-scaled hourly stress. CI applies
it and rebuilds the native libraries and Kotlin bindings.

Build by hand:

```bash
git clone https://github.com/tanarchytan/whoop-rs && cd whoop-rs && git checkout 69eebfc
git apply ../noopraw/engine/personal-fit.patch
# whoop-rs expects a sibling btleplug fork: drop [patch.crates-io] from Cargo.toml if you don't have it.
python3 tools/sync-jnilibs.py --sync --app-src ../noopraw/android/app/src
```

## Sleep cleanup (always on)

Applied after staging, to every newly analysed night:

- A daytime session (centred 11:00-20:00) with under 30 minutes asleep and under 50 % efficiency is dropped:
  sitting still, not a nap. The app also deletes such sessions already stored, unless they were edited.
- More than two hours of wake before the first, or after the last, half hour that is at least 80 % asleep is
  cut to 30 and 15 minutes. Wake in the middle of a night is left alone.

## Hourly stress (always on)

- Each hour is compared with the typical (median) hour of the same day, or of the same night, not with its
  calmest quarter. HR and RMSSD differences are averaged, with a smallest spread of 10 bpm and 15 ms.
- A typical hour reads 1.0; high (2.0 and above) needs a clear rise. The app leaves out hours holding 15
  minutes or more of a recorded workout.
- This is the app's own scale. WHOOP exports carry no stress values, so it cannot be checked against WHOOP.

## How the fit decides

- Recovery: a logistic over the same drivers as the shipped score, pulled toward the shipped weights.
- Workout strain: `a·ln(1 + TRIMP/b)` on five heart-rate-reserve zones starting at 40 %.
- Daily strain: each day's load is Banister TRIMP above 18 % of heart-rate reserve, on the same log curve.
  The curve is fitted so that the percentiles of the strap days land on the percentiles of the export's day
  strain. No day is paired with a day, so this sets the scale and cannot be verified day by day.
  Needs 30 days on each side (a strap day needs 14 h of wear).
- Recovery and workout strain are trained on the older samples and judged on the newest 30 %. Each is offered
  only when the mean error against WHOOP drops by at least 1 point (0-100) and by more than its standard error.
- Needs 30 scored days for recovery and 20 workouts with zone percentages for strain.
- Calories: kcal per hour against heart rate, from the newest 200 workouts (time-weighted 10 bpm bands, never
  falling, anchored at the Harris-Benedict resting rate at 60 bpm). Judged like the other two, offered only when
  the mean miss drops by at least 10 kcal per workout. Days and workouts are billed second by second on it.
  Needs 20 workouts with energy and average heart rate. Daily totals are not checked against WHOOP.
- WHOOP's numbers are the reference, not a physiological ground truth.
