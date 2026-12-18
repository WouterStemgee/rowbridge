import pytest

from rowerbridge import domyos


def status_frame(**fields: int) -> bytes:
    """A 26-byte status frame with values at QZ's byte offsets."""
    frame = bytearray(domyos.STATUS_FRAME_LENGTH)
    frame[0], frame[1] = 0xF0, 0xBC
    frame[2:4] = fields.get("strokes", 0).to_bytes(2, "big")
    frame[6:8] = fields.get("pace", 0).to_bytes(2, "big")
    frame[9] = fields.get("spm", 0)
    frame[10:12] = fields.get("kcal", 0).to_bytes(2, "big")
    frame[12:14] = fields.get("distance_x10", 0).to_bytes(2, "big")
    frame[14] = fields.get("resistance", 0)
    frame[18] = fields.get("hr", 0)
    frame[-1] = domyos.checksum(frame[:-1])
    return bytes(frame)


def test_short_commands_carry_a_valid_checksum():
    short_commands = [command for command, _ in domyos.INIT_WRITES
                      if command[0] == domyos.FRAME_START and len(command) <= 4] + [domyos.POLL]
    for command in short_commands:
        assert command[-1] == domyos.checksum(command[:-1]), command.hex()


@pytest.mark.parametrize("head, tail", [(7, 8), (9, 10)])
def test_split_commands_carry_a_valid_checksum_when_joined(head, tail):
    command = domyos.INIT_WRITES[head][0] + domyos.INIT_WRITES[tail][0]
    assert command[-1] == domyos.checksum(command[:-1])


def test_parse_status_frame_reads_qz_offsets():
    frame = status_frame(strokes=132, pace=125, spm=24, kcal=45, distance_x10=84, resistance=5, hr=140)
    reading = domyos.parse_status_frame(frame)
    assert reading == domyos.ConsoleReading(
        stroke_count=132, pace_s_per_500m=125, stroke_rate_spm=24, energy_kcal=45,
        console_distance=8.4, resistance=5, heart_rate_bpm=140,
    )


def test_parse_status_frame_rejects_other_lengths():
    with pytest.raises(ValueError):
        domyos.parse_status_frame(bytes(20))


def test_assembler_passes_whole_frames_through():
    frame = status_frame(strokes=1)
    assert domyos.FrameAssembler().feed(frame) == frame


def test_assembler_joins_a_frame_split_over_two_notifications():
    frame = status_frame(strokes=7)
    assembler = domyos.FrameAssembler()
    assert assembler.feed(frame[:20]) is None
    assert assembler.feed(frame[20:]) == frame


def test_assembler_skips_short_replies_before_a_status_frame():
    frame = status_frame(strokes=3)
    assembler = domyos.FrameAssembler()
    assert assembler.feed(bytes.fromhex("f0c9b9")) is None
    assert assembler.feed(frame) == frame
