#!/usr/bin/env python3
"""Touchpad travel when touch input stalls: a replay of HidMotionEngine.handleTouch (BT HID).

The finger moves at a steady speed for 0.6 s. Touch input delivers the finger position at frame times,
optionally with stalls; the first delivery at or after the end of the stroke delivers its end, so the whole
stroke always arrives. The app samples the accumulated travel at the 100 Hz sensor clock, and the transfer
estimates speed from travel per sample, as handleTouch does (same constants, 1600 DPI). Each cell is the
pointer travel divided by the travel at the true finger speed. See docs/architecture.md.
"""
TAU_S = 0.03                          # HidMotionEngine.TOUCH_SPEED_TAU_S
SPEED_SLOW, SPEED_FAST = 15.0, 150.0  # TOUCH_SPEED_SLOW / TOUCH_SPEED_FAST, mm/s
GAIN_SLOW, GAIN_FAST = 6.0, 45.0      # TOUCH_GAIN_SLOW / TOUCH_GAIN_FAST, px/mm at 1600 DPI
SAMPLE_S = 0.01                       # the sensor clock
STROKE_S = 0.6


def gain(speed):
    t = min(max((speed - SPEED_SLOW) / (SPEED_FAST - SPEED_SLOW), 0.0), 1.0)
    return GAIN_SLOW + (GAIN_FAST - GAIN_SLOW) * t * t * (3 - 2 * t)


def deliveries(rate_hz, stall_every=0, stall_s=0.0):
    times, t, n = [], 0.0, 0
    while True:
        times.append(t)
        if t >= STROKE_S:
            return times
        n += 1
        t += 1 / rate_hz
        if stall_every and n % stall_every == 0:
            t += stall_s


def ratio(speed, rate_hz, stall_every=0, stall_s=0.0):
    times = deliveries(rate_hz, stall_every, stall_s)

    def position(at):  # cumulative hundredths of a millimetre, as the touch packet carries it
        last = max((d for d in times if d <= at), default=None)
        return 0.0 if last is None else round(speed * min(last, STROKE_S) * 100) / 100

    smooth, travel, prev, t = 0.0, 0.0, None, 0.0
    while t <= times[-1] + 3 * SAMPLE_S:
        pos = position(t)
        if prev is not None:
            step = abs(pos - prev)
            smooth += SAMPLE_S / (TAU_S + SAMPLE_S) * (step / SAMPLE_S - smooth)
            if step > 0:
                travel += step * gain(smooth)
        prev, t = pos, t + SAMPLE_S
    return travel / (speed * STROKE_S * gain(speed))


if __name__ == "__main__":
    cases = [("60 Hz", (60,)), ("90 Hz", (90,)), ("120 Hz", (120,)),
             ("60 Hz, 50 ms stall every 100 ms", (60, 6, 0.05)),
             ("60 Hz, 100 ms stall every 50 ms", (60, 3, 0.1))]
    print("finger speed | " + " | ".join(name for name, _ in cases))
    for speed in (20, 35, 50, 75, 100, 150, 200):
        cells = (f"{ratio(speed, *args):.2f}".center(len(name)) for name, args in cases)
        print(f"{speed:5d} mm/s   | " + " | ".join(cells))
