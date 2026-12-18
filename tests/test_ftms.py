"""Round-trip the bridge's FTMS output through rower_probe's independent decoder."""

from rower_probe import describe_machine_features, parse_rower_data

from rowerbridge import ftms
from rowerbridge.session import RowingState


def state(heart_rate: int | None = 140) -> RowingState:
    return RowingState(stroke_rate_spm=24, stroke_count=132, distance_m=845.4, pace_s_per_500m=125,
                       power_w=179, energy_kcal=45, heart_rate_bpm=heart_rate, elapsed_s=192)


def test_rower_data_decodes_to_the_same_values():
    decoded = parse_rower_data(ftms.encode_rower_data(state()))
    assert decoded == {
        "stroke_rate_spm": 24.0, "stroke_count": 132, "distance_m": 845, "pace_s_per_500m": 125,
        "power_w": 179, "energy_kcal": 45, "energy_kcal_per_hour": 0xFFFF, "energy_kcal_per_minute": 0xFF,
        "heart_rate_bpm": 140, "elapsed_s": 192,
    }


def test_rower_data_fits_in_one_default_ble_packet():
    assert len(ftms.encode_rower_data(state())) <= 20


def test_heart_rate_is_left_out_when_unknown():
    decoded = parse_rower_data(ftms.encode_rower_data(state(heart_rate=None)))
    assert "heart_rate_bpm" not in decoded


def test_feature_value_lists_what_the_bridge_sends():
    description = describe_machine_features(ftms.FEATURE_VALUE)
    for feature in ("cadence", "total distance", "pace", "expended energy", "heart rate", "elapsed time", "power"):
        assert feature in description
    assert "nothing (no app control)" in description


def test_control_point_accepts_session_commands_and_rejects_the_rest():
    assert ftms.control_point_response(bytes([ftms.REQUEST_CONTROL])) == bytes([0x80, 0x00, 0x01])
    assert ftms.control_point_response(bytes([ftms.START_OR_RESUME])) == bytes([0x80, 0x07, 0x01])
    assert ftms.control_point_response(bytes([0x05, 0x64, 0x00])) == bytes([0x80, 0x05, 0x02])  # set target power
    assert ftms.control_point_response(b"") is None
