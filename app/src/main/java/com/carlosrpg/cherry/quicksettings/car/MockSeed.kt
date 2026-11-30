package com.carlosrpg.cherry.quicksettings.car

import app.jconfig.carbus.carinfo.AssistIds
import app.jconfig.carbus.carinfo.BatteryMode
import app.jconfig.carbus.carinfo.EnergyFlowIds
import app.jconfig.carbus.carinfo.NewEnergyIds
import app.jconfig.carbus.carinfo.OutsideTempSpec
import app.jconfig.carbus.carinfo.ReadOnlyCounters
import app.jconfig.carbus.carinfo.RegenLevel
import app.jconfig.carbus.carinfo.ClimateSwitch
import app.jconfig.carbus.carinfo.FcwLevel
import app.jconfig.carbus.carinfo.TelemetryIds
import app.jconfig.carbus.carinfo.VDEventCarInfo
import app.jconfig.carbus.mock.MockCarBus
import app.jconfig.carbus.carinfo.EnergyFlow
import com.carlosrpg.cherry.quicksettings.consumption.Sample

/**
 * A month of made-up driving for the emulator's consumption chart: each day a battery stretch
 * with some regeneration, an engine-charging stretch, then a night on the charger (a gap). The
 * tank drains and is refilled every two weeks.
 */
fun demoConsumption(now: Long): List<Sample> {
    val day = 24 * 3_600_000L
    val samples = mutableListOf<Sample>()
    // Ends where the mock car stands: 12 345 km, 456.7 L burned.
    var km = 12_345.0 - 30 * 40
    var fuel = 420.0
    var tank = 80
    for (d in 30 downTo 1) {
        var t = now - d * day + 8 * 3_600_000L
        var soc = 90
        if (d % 14 == 0) tank = 95
        for (i in 0 until 40) {
            val flow = when {
                i < 26 -> if (i % 6 == 5) EnergyFlow.REGEN_BRAKE else EnergyFlow.ELECTRIC
                i < 36 -> EnergyFlow.RUNNING_GENERATE
                else -> EnergyFlow.ELECTRIC
            }
            samples += Sample(t, km, soc, tank, fuel, flow)
            t += 75_000L
            km += 1.0
            when (flow) {
                EnergyFlow.RUNNING_GENERATE -> { soc += 1; fuel += 0.1 + (d % 3) * 0.02; if (i % 3 == 0) tank -= 1 }
                EnergyFlow.REGEN_BRAKE -> soc += 0
                else -> if (i % 4 != 3) soc -= 1 + (d % 2)
            }
            soc = soc.coerceIn(5, 100)
        }
    }
    return samples
}

/** A plausible parked PHEV for the emulator. Writes go through the mock's command→status map. */
fun seededMockBus(): MockCarBus = MockCarBus().apply {
    val energy = VDEventCarInfo.MODULE_NEW_ENERGY
    val readonly = VDEventCarInfo.MODULE_READONLY_INFO
    sendItemValue(energy, TelemetryIds.ITEM_BATTERY_SOC, 72)
    sendItemValue(energy, NewEnergyIds.ITEM_CHARGING_STOP_SOC, 90)
    sendItemValue(energy, NewEnergyIds.ITEM_ENERGY_RECYCLE_LEVEL, RegenLevel.MEDIUM.command)
    sendItemValue(energy, NewEnergyIds.ITEM_SOC_MANAGER_TYPE, BatteryMode.SMART.command)
    sendItemValue(energy, NewEnergyIds.ITEM_SOC_TARGET, 50)
    sendItemValues(energy, NewEnergyIds.ITEM_ELECTRIC_RANGE, intArrayOf(0, 58))
    sendItemValues(readonly, TelemetryIds.ITEM_RANGE_KM, intArrayOf(0x02, 0x2A)) // 554 km
    sendItemValues(readonly, TelemetryIds.ITEM_FUEL_PERCENT, intArrayOf(0x01, 0xC2)) // 45.0 %
    sendItemValue(VDEventCarInfo.MODULE_HVAC, ClimateSwitch.AC.item, ClimateSwitch.AC.command(true))
    sendItemValue(VDEventCarInfo.MODULE_HVAC, OutsideTempSpec.ITEM_ID, (14 + OutsideTempSpec.RAW_OFFSET) * 2)
    sendItemValue(AssistIds.MODULE, AssistIds.ITEM_AEB, 1)
    sendItemValue(AssistIds.MODULE, AssistIds.ITEM_AUTO_HOLD, 1)
    sendItemValue(AssistIds.MODULE, AssistIds.ITEM_LANE_DEPARTURE_PREVENTION, 0)
    sendItemValue(readonly, AssistIds.ITEM_POWER_MODE, 2) // ignition on
    sendItemValues(AssistIds.MODULE, FcwLevel.ITEM, FcwLevel.STANDARD.command(null))
    sendItemValue(VDEventCarInfo.MODULE_HVAC, ClimateSwitch.SYNC.item, ClimateSwitch.SYNC.command(false))
    // Consumption log inputs: electric driving, 12 345 km, 456.7 L burned so far, 2WD.
    sendItemValue(energy, EnergyFlowIds.ITEM_ENERGY_FLOW_MODE, EnergyFlowIds.ENERGY_FLOW_MODE_2WD_ELECTRIC)
    sendItemValues(readonly, ReadOnlyCounters.ITEM_GRAND_TOTAL_KM, intArrayOf(0, 0, 0x30, 0x39))
    sendItemValues(readonly, ReadOnlyCounters.ITEM_SUM_FUEL, intArrayOf(0, 0, 0x11, 0xD7))
    sendItemValue(EnergyFlowIds.MODULE_CAR_SETTING, EnergyFlowIds.ITEM_CAR_SETTING_DRIVE_FORM, 1)
}
