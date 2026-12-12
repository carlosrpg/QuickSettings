# Trip recording: what jconfig shows (captured 2026-12-12)

Screens of jconfig 2.1.0 (Estatísticas → Viagens / Consumo / Performance) are in this folder, with
`dumpsys location` and jconfig's package dump. jconfig's code is encrypted, so everything below
comes from what its screens show, not from its code.

## What a trip is
- The trip ends once the car has stayed parked for a chosen time: setting "Encerrar a viagem após
  estacionar", options Na hora / 5 / 10 / 30 / 60 min. One trip can therefore cover several
  ignition cycles: in the hybrid trip the duration is 4h42 but the driving time 3h22.
- Average speed = distance / driving time, not total duration (275 km / 3h22 = 81 km/h;
  19 km / 31 min = 36 km/h).
- Most distances are whole km (19,0 / 26,0 / 275,0), which suggests the odometer difference
  (ITEM_GRAND_TOTAL_KM, whole km). Short trips show 0,6 km, probably from GPS or the 0.1 km counter.
- GPS: jconfig asks for the `gps` provider every 2 s. The car's navi, carlan and TSP services keep
  GPS running at 1 s all the time, so a PASSIVE_PROVIDER listener gets fixes at no extra cost.

## List row
Thumbnail of the route (blue line, green start dot, red end dot), date and time, start → end
street ("Rua X, 360"; "Local desconhecido" when the geocoder fails), distance · duration ·
average speed · fuel L · kWh (prefixed "≈" when estimated), cost on the right ("—" when unknown).

## Detail ("Números")
Distance, duration, driving time, average speed, maximum speed, fuel L, L/100 km,
electric energy used kWh, kWh/100 km, **energy recharged by the engine kWh, energy recovered
by braking kWh, energy delivered by the battery kWh** (EV trip: 4,98 delivered − 1,65 braking
− 0,00 engine = 3,33 used), electric km, km on the engine, battery % start → end, fuel level %
start → end, total cost. Map (Geoapify dark tiles), then the full start and end addresses, then
a delete button.

When the battery energy items aren't available (the hybrid trip), it shows "Energia usada
(estimada)" instead, without the three energy rows.

## Cost
Prices are set in Consumo → Preços. Inferred from the trips: about R$ 0,86/kWh and R$ 6,50/L
(3,33 kWh → R$ 2,86; 17,8 L + 5,87 kWh → R$ 120,80).

## Open questions for offline research (Firmware Research)
- Which CAR_INFO items carry energy delivered by the battery, energy recovered by braking,
  energy from the engine, and electric/engine km? The Consumo tab says "Redefina para medir a
  energia pela bateria", so these look like trip-computer counters that a reset starts. Look in
  `ReadOnlyID`/`NewEnergyID` and in SVSetting's / SVMeterInteraction's energy screens.
- Check the formats of `ReadOnlyCounters` on the car (static confidence only so far).
- "Recarga detectada" (36 % → 100 %) offers to reset trip A/B. That is a write, so it stays out
  unless the user confirms it.
