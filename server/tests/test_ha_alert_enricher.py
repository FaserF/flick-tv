"""Unit tests for strict appliance filtering, HA alert enrichment, and LED filtering."""

from __future__ import annotations

from datetime import UTC, datetime, timedelta

from server.hermes_hub.ha_alert_enricher import (
    extract_ha_problem_alerts,
    is_appliance_truly_active,
    is_noisy_light_entity,
)


def test_rejects_idle_programs_automations_and_stale_done():
    now = datetime(2026, 12, 26, 6, 0, tzinfo=UTC).timestamp()
    stale_iso = (datetime(2026, 12, 26, 4, 0, tzinfo=UTC)).isoformat()
    fresh_iso = (datetime(2026, 12, 26, 5, 55, tzinfo=UTC)).isoformat()

    assert is_appliance_truly_active("input_select.rice_cooker_program", "schnelles Kochen", fresh_iso, now) == (False, False)
    assert is_appliance_truly_active("automation.remind_for_finished_airfryer", "on", fresh_iso, now) == (False, False)
    assert is_appliance_truly_active("input_text.airfryer_last_done_ts", "2026-12-26", fresh_iso, now) == (False, False)
    assert is_appliance_truly_active("sensor.airfryer_state", "fertig", stale_iso, now) == (False, False)
    assert is_appliance_truly_active("sensor.airfryer_state", "fertig", "", now) == (False, False)
    assert is_appliance_truly_active("sensor.washer_state", "fertig", fresh_iso, now) == (True, True)
    assert is_appliance_truly_active("sensor.washer_state", "washing", fresh_iso, now) == (True, False)
    assert is_appliance_truly_active("sensor.airfryer_timer", "12", fresh_iso, now) == (True, False)
    assert is_appliance_truly_active("sensor.airfryer_timer", "1", fresh_iso, now) == (True, True)
    assert is_appliance_truly_active("sensor.airfryer_timer", "0", fresh_iso, now) == (False, False)


def test_extracts_sentinel_advisories_and_correlates_oracle_vm():
    states = [
        {
            "entity_id": "binary_sensor.ha_sentinel_security_advisory_alert",
            "state": "on",
            "attributes": {
                "friendly_name": "HA Sentinel Security Advisory Alert",
                "device_class": "problem",
                "critical_or_high_count": 2,
                "advisories": [
                    {"finding_id": "6bee8b1989bf67", "integration_name": "Google Find My Device"},
                ],
            },
        },
        {
            "entity_id": "binary_sensor.oracle_vm_warnhinweise",
            "state": "on",
            "attributes": {
                "friendly_name": "Oracle VM Warnhinweise",
                "device_class": "problem",
            },
        },
        {
            "entity_id": "sensor.oracle_vm_freier_speicherplatz",
            "state": "27.80",
            "attributes": {"unit_of_measurement": "GB"},
        },
        {
            "entity_id": "sensor.oracle_vm_status",
            "state": "Idle",
            "attributes": {},
        },
    ]
    alerts = extract_ha_problem_alerts(states)
    by_id = {a["entity_id"]: a for a in alerts}
    assert by_id["binary_sensor.ha_sentinel_security_advisory_alert"]["detail"] == "2 kritisch: Google Find My Device"
    assert "6bee8b1989bf67" not in by_id["binary_sensor.ha_sentinel_security_advisory_alert"]["detail"]
    oracle_detail = by_id["binary_sensor.oracle_vm_warnhinweise"]["detail"]
    assert "27.80 GB" in oracle_detail
    assert "Idle" in oracle_detail


def test_filters_router_status_leds_from_lights():
    assert is_noisy_light_entity("light.xiaomi_ax3600_led_blue_network", "Xiaomi AX3600 LED blue:network") is True
    assert is_noisy_light_entity("light.router_status_led", "LED blue:system") is True
    assert is_noisy_light_entity("light.living_room_lamp", "Stehlampe Esstisch") is False
    assert (datetime.now(UTC) - timedelta(minutes=1)).timestamp() > 0
