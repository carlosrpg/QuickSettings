# Trip figures: what the car really sends, and what the reviews found

What 37 recorded trips of one Jaecoo J7 PHEV showed, how a trip's figures are chosen because of it, and what two rounds of
review of that code turned up. Trips are named by length only: routes, addresses and dates stay out of this public
repository. [HANDOFF.md](HANDOFF.md) and [NOTES.md](NOTES.md) are older; where they differ, this file is right.

"E" is the CarInfo module `MODULE_NEW_ENERGY`, "R" is `MODULE_READONLY_INFO`.

## What each item holds

| Item | Holds | How sure |
|---|---|---|
| E44 | The charge in 0.01 % steps, two bytes, high first | **Proven**: agrees with the gauge's whole percent on practically every one of some 25,000 polls, and moves smoothly with the driving |
| E108 | Power going into the battery, × 0.1 kW: braking, the engine or a plug | **Proven** for its meaning. It is gross: over one stretch on a plug it added up to 1.21 kWh while the charge rose by 0.5 to 0.6, the rest most likely running the air conditioning. So "recharged by the engine" may read high. The energy and km/L don't use it |
| E8 | Energy-flow mode | Reads "plug connected" at nearly every stop, plug or not (92 of 98 readings standing still; the rest say "electric"), so it can't tell a plug. No recorded row shows a stop with the engine running (see "Open") |
| R82, R36 | Average over the last 50 km (kWh, L per 100 km). R52 and R53, named "after running", always read the same two values | **Proven**. They are not per ignition cycle, so they can't give one trip's energy |
| R82 | Counts driving only, net of what the engine and braking put back | **Shown**: 6 % of charge used standing still, over several short trips, did not move it |
| R40, R81, R37 | Km, kWh/100 km and L/100 km since Trip B was cleared | Static analysis only: none of the 37 trips recorded them. That R81 leaves standing still out as R82 does is **assumed** |
| R24 | Fuel used since the reset, × 0.1 L | Goes up as the engine runs. Too coarse for a short engine run: ± 0.04 L |
| R119 | The speed on the car's display; no reading at 0 | **Proven**, and the way to a speed when the usual item reads 0 on the move |
| R74 | Engine running? | **Not to be trusted alone**: it came to read 1 on a trip that burnt no fuel, with a plug in |
| R70, E0, E105, E136 | Nothing usable: always 0, or no relation to the trip | Dropped |

What 100 % of the gauge gives is not settled: different fits to these trips say 14.5 to 17.6 kWh, the car's setting has learnt 16.8,
and the label says 18.3. A trip's charge has to be split into driving and standing before it is held against a car's average: in one
fit the same trips gave 16.7 kWh with the standing use left out and 14.2 with it in.

## How a trip's figures are chosen

Each figure is worked out in every way the trip allows, each with an estimate of its error, and the surest is shown
([`Estimates.kt`](../../app/src/main/java/com/carlosrpg/cherry/quicksettings/trip/Estimates.kt)).

| Figure | Ways | Which tends to win |
|---|---|---|
| Energy | The charge × the capacity; Trip B's average × the distance, plus the standing use | The charge once the capacity is learnt, or with long stops; Trip B before that |
| Litres | The car's counter; its average since the clear × the distance | The average, when the two agree |
| Km the fuel answers for | The engine's km plus those its charge is good for; the whole distance less those the battery's net use is good for | The first with little engine; the second when the charge ends near where it began |

Trip B corrects the rest only through the battery's capacity, and only by trips on the battery alone that agree with it.
A trip where the two are further apart than twice their errors keeps the charge's figure and says `charge differs`.

km/L before and after, on the recorded trips that burnt fuel:

| Trip | Before | Now |
|---|---|---|
| 22.5 km, 12.5 on the engine | 7.75 | 12.1 ± 0.6 |
| 48 km | 9.6 | 10.1 ± 2.6 |
| 41.6 km, 0.1 L | a made-up number | none: the error is over 50 % |
| 59.4 km, 0.4 L | a made-up number | none |

On about 140 simulated trips ([`EstimatesTest`](../../app/src/test/java/com/carlosrpg/cherry/quicksettings/trip/EstimatesTest.kt)) the mean
error is 2 % for the energy (6.4 % by the charge alone, 6.5 % by Trip B alone) and 1.4 % for km/L (7.1 % and 1.4 % by either way
alone, 23 % by the engine's km only). The simulated car shares the code's assumptions: it ranks the ways, it doesn't prove the figures.

## Rejected

- **A trip's energy from the "after running" averages** (R52, R53, R82): they are the last-50-km ones under another name.
- **Taking Trip B as the truth and scaling everything to it.** It comes in tenths and most likely leaves standing still out, so on
  short trips the charge is closer.
- **Telling a plug by the flow mode**: nearly every stop looks like one.

## What the last review found

Two independent reviews of the code, one of the maths (with its own simulated car and the recorded rows replayed) and one of
the state, the upgrade path and the site. Each point was checked before it was changed.

### Fixed, each with a test unless noted

| Found | What it did | Now |
|---|---|---|
| The kWh/100 km changed meaning with the surer way | Over the whole distance by Trip B, over the battery's km by the charge. The live figure could jump by some 17 kWh/100 km as the lead changed. Both reviews found it | One meaning, whole distance, on any trip Trip B counted and agrees with |
| Trip B might count standing still after all | The capacity learnt would grow (up to 20 kWh for a true 16.8) and then agree with the wrong energy, hiding the error | The standing use counts in full as Trip B's possible error, and a trip that stood for over 5 % of its driving energy teaches nothing. Costs some precision: 2 % mean error in the simulation instead of 1.3 % |
| A gap of over a minute on the move | Counted as standing still, or as a plug with the engine on; taught too large a capacity | The km driven meanwhile say which it was |
| No charge value on the first poll after a gap | A plug's charge was counted as negative use | The gap stays open until a charge is read |
| A misread of the fuel counter while it is low | 3.4 L instead of 0.3 | A jump counts only when the next reading bears it out |
| Small rises at rest | Dropped while the falls after them counted, so many stops added up to use that never was | Under 1 % at one stop is the gauge settling and is given back; more is a plug |
| Braking's last bit, seconds after the stop | Went to standing still; 2 to 8 % too small a capacity in the simulation, by how late it comes | Up to 6 s after the stop is still driving |
| The error ignored what went in and out | The 22.5 km trip had about 4.7 kWh in and 0.11 net, and claimed ± 0.01 kWh | 2 % of what went into the battery is added to both ways' errors |
| Setting the capacity by hand kept the learnt certainty | Good Trip B figures were turned down as `charge differs` | Setting it starts the learning over (no test: it is in the recorder) |
| The usual rate mixed old and new kWh | About 21 % high here, for trips with few km on the battery | Only measured stretches count once there are any, in kWh of today's capacity |
| An engine idling under one 0.1 L step could teach the capacity | A small bias | Any start of the engine rules the trip out |
| Updating the app with a trip open | One trip would show no engine gain | Trip B is left out of that one trip (no test: it is in the recorder) |
| The site said a phone pairs only on the car's Wi-Fi | Wrong: it pairs over the internet too, with the code and a tap in the car | Text corrected in the three languages and in the README |
| The site's form could send the car's code to the site | Only if its script failed to load | The field has no name, so the browser has nothing to send |

An earlier round, before this one, also fixed: an engine on from start to end counted as no run; the engine's charge at a stop missing
from Trip B's gain; R119 not read when the other speed item was missing; and Trip B and the charge "agreeing" at three times their errors.

### Open: needs the car, or not worth a change yet

- **Does Trip B count standing still?** On a stop of several minutes with the engine off, see whether R40 × R81 / 100 grows as the
  charge falls. Both are in each trip's `checks.rows` once a minute. If it doesn't, `STANDING_SHARE` can go back down.
- **What does E8 say at a stop with the engine running?** If "plug connected", the engine reads as off there: its charge would be
  taken for a plug's and the starts counted too often. The rows hold the flow beside E108.
- **How late does E44 follow braking?** One row a minute can't tell; 6 s is a guess.
- **Does clearing Trip B also reset R24 and R25?** The app's log keeps both from before and after each clear.
- **The last trip's km after a cold start.** If the app restarts with no trip open and the car still shows the last cycle's km, the new
  trip counts them. Older than this work, and not seen to happen.
- **Some items are read twice per poll** with Trip B on (26 reads every 2 s instead of 21 before): not measured as a problem.
- Figures with the engine rest on four real trips, none of them with minute rows, and those with Trip B on none.
