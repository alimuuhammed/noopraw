# Engine patch

The app's calculations live in [whoop-rs](https://github.com/tanarchytan/whoop-rs) (PolyForm Noncommercial
1.0.0). `personal-fit.patch` adds the opt-in fit of recovery and strain to the wearer's imported WHOOP
export, on top of commit `69eebfc`. CI applies it and rebuilds the native libraries and Kotlin bindings.

Build by hand:

```bash
git clone https://github.com/tanarchytan/whoop-rs && cd whoop-rs && git checkout 69eebfc
git apply ../noopraw/engine/personal-fit.patch
# whoop-rs expects a sibling btleplug fork: drop [patch.crates-io] from Cargo.toml if you don't have it.
python3 tools/sync-jnilibs.py --sync --app-src ../noopraw/android/app/src
```

## How the fit decides

- Recovery: a logistic over the same drivers as the shipped score, pulled toward the shipped weights.
- Strain: `a·ln(1 + TRIMP/b)` on five heart-rate-reserve zones starting at 40 %. It applies to workouts
  only: the export carries zone times per workout, not per day, so daily strain cannot be checked.
- Each is trained on the older samples and judged on the newest 30 %. It is offered only when the mean
  error against WHOOP drops by at least 1 point (0-100) and by more than its standard error.
- Needs 30 scored days for recovery and 20 workouts with zone percentages for strain.
- WHOOP's numbers are the reference, not a physiological ground truth.
