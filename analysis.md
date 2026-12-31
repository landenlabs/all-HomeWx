# Night setpoint analysis (2026-12-30)

**Question:** with 70°F required 8am-11pm, what should the heat be set to from 11pm to 8am?

**Conclusion: 65°F.** In the thermal model it cuts furnace time about 8% versus holding 70°F
(5-9% across fits). In December weather, going down to 60°F adds less than 1 point more, because
the house seldom cools that far overnight, and cold-morning recovery takes about 90-115 min instead of 35-45.

| Night setting | Furnace h/day | Saved vs 70°F | Typical low |
|---|---|---|---|
| 70 | 4.6 | - | 70 |
| 68 | 4.4 | 4% | 68 |
| **65** | **4.2** | **8%** | **65** |
| 62 | 4.2 | 9% | 63 |
| 60 | 4.2 | 9% | 63 |

## Colder nights (January-February)
Same 30 days of weather shifted colder, with 70°F reached by 8am. Ranges are the two model fits.

| | December (36°F nights) | 10° colder (26°F) | 20° colder (16°F) |
|---|---|---|---|
| Furnace use holding 70°F | 4.2-4.6 h/day | 5.8-6.7 h/day | 7.4-8.7 h/day |
| Saved with 65°F | 12-23 min/day | 13-26 min/day | 14-28 min/day |
| Saved with 60°F or hybrid | 13-26 min/day | 16-32 min/day | 19-37 min/day |
| **Extra from 60°F over 65°F** | **2-3 min/day** | **3-6 min/day** | **5-9 min/day** |
| Typical recovery from 65°F | 60-70 min | 65-80 min | 75-95 min |
| Typical recovery from 60°F | 90-100 min | 120-140 min | 150-180 min |

- 65°F still gets about 75-80% of the savings, with a much shorter recovery.
- 60°F becomes a real setting: the typical low is about 63°F in December, 61°F at 10° colder, 60°F at 20° colder.
- The furnace should keep up: about 9-11 h on the coldest simulated day (20° colder).
- Modeled recovery from 65°F is cautious: real December mornings took about 35-45 min.

### Hybrid: 60°F at 11pm, 65°F at 7am, 70°F at 8am
- The 7-8am recovery is about the same as from a steady 65°F; the 60 to 65 part happens before 7am.
- If the thermostat starts early to meet each target, it uses the same energy as a plain 60°F setback.
- Without early start, the model reaches 70°F about 60-70 min after 8am in December weather
  (probably nearer 40 min in practice).

### Plan
- Simplest: 65°F all night.
- Most savings: the hybrid. For 70°F by 8am, heating may need to start about 5:30-6:00am on nights in
  the 20s and nearer 5:00am in the teens. If the thermostat does not start early by itself, move the
  steps to about 6:00am (65°F) and 7:00am (70°F).
- Nights near or below 10°F: 65°F, for faster recovery and less risk of frozen pipes.
- After the first real cold spell, rerun with the new data, including a few steady 65°F nights.

## Files
- `cold_weather_schedules.py` - hybrid and colder-weather comparison; writes `cold_weather_results.csv`
- `night_setpoint_analysis.py` - reads `../samples/`, fits the model, writes `results.txt` and `setpoint_summary.csv`
- `results.txt` - fits, model-vs-actual check, all setpoints, uncertainty, actual recoveries
- `setpoint_summary.csv` - setpoint table for each of the three fits

Run: `python3 night_setpoint_analysis.py` and `python3 cold_weather_schedules.py` (numpy, scipy, pandas). Dates are fixed in the script;
update them to include newer data.

## Caveats
- About 21 nights at 60°F, 7 at 65°F, only 1 at 70°F. Savings come from the model, not a direct comparison.
- Typical model error is 14-24 min per night; it runs about 13 min low on 65°F nights.
- Sunshine is not recorded, only approximated by time of day.
- Coldest data is 24°F; results below that, including much of the colder-nights table, are extrapolated.
- Wind effect is weak and uncertain: about 3% more loss per 10 mph (0-13%).
- Assumes a single-stage furnace, not a heat pump with backup heat.
