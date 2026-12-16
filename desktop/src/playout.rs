//! Stereo 48 kHz. Keep the device callback independent of window redraws.
// The phone timestamps capture at the end of each block, in video clock units.
use std::collections::VecDeque;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
pub static VIDEO_DELAY_MS: AtomicU64 = AtomicU64::new(0);

const PER_MS: usize = 96;
#[derive(Default)]
struct State {
    samples: VecDeque<i16>,
    end: u64,
    clock: Option<(u64, Instant)>,
    playing: bool,
}
#[derive(Clone, Default)]
pub struct Playout(Arc<Mutex<State>>);
impl Playout {
    pub fn reset(&self) {
        *self.0.lock().unwrap() = State::default()
    }
    pub fn push(&self, pts: u64, pcm: Vec<i16>) {
        let mut s = self.0.lock().unwrap();
        if pts.abs_diff(s.end) > 250_000 {
            *s = State::default()
        }
        s.end = pts;
        s.samples.extend(pcm);
        // Retain the newest audio after a network stall, not the oldest.
        if s.samples.len() > PER_MS * 80 {
            let n = s.samples.len() - PER_MS * 35;
            s.samples.drain(..n);
        }
    }
    pub fn wait(&self, pts: u64, arrival: Instant, extra: u64) -> Duration {
        let s = self.0.lock().unwrap();
        let Some((head, at)) = s.clock else {
            return Duration::ZERO;
        };
        let elapsed = at.elapsed();
        if elapsed > Duration::from_millis(80) || head.abs_diff(pts) > 250_000 {
            return Duration::ZERO;
        }
        // Android timestamps REMOTE_SUBMIX when it is read, after the source
        // mixer. Let the user compensate for that unreported delay in movie mode.
        let ahead = pts
            .saturating_add(extra * 1000)
            .saturating_sub(head.saturating_add(elapsed.as_micros() as u64));
        Duration::from_micros(ahead)
            .min(Duration::from_millis(65 + extra).saturating_sub(arrival.elapsed()))
    }
}
impl sdl2::audio::AudioCallback for Playout {
    type Channel = i16;
    fn callback(&mut self, out: &mut [i16]) {
        out.fill(0);
        let Ok(mut s) = self.0.try_lock() else { return };
        if !s.playing && s.samples.len() < PER_MS * 20 {
            return;
        }
        s.playing = true;
        let now = Instant::now();
        let measured = s
            .end
            .saturating_sub((s.samples.len() * 1000 / PER_MS) as u64);
        // Packet arrival is bursty. Slew the clock by at most 0.5 ms per
        // callback so a TCP burst cannot collapse several video deadlines.
        let mut head = measured;
        if let Some((old, at)) = s.clock {
            let predicted = old.saturating_add(now.duration_since(at).as_micros() as u64);
            if measured.abs_diff(predicted) < 50_000 {
                head = measured.clamp(predicted.saturating_sub(500), predicted.saturating_add(500));
            }
        }
        s.clock = Some((head, now));
        let n = out.len().min(s.samples.len());
        for (dst, sample) in out.iter_mut().zip(s.samples.drain(..n)) {
            *dst = sample
        }
        if n < out.len() {
            // A brief underflow should not release every queued picture.
            // wait() expires the playback clock after 80 ms.
            s.playing = false;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use sdl2::audio::AudioCallback;
    #[test]
    fn overflow_keeps_newest_and_reset_clears_clock() {
        let mut p = Playout::default();
        p.push(100000, vec![1; PER_MS * 75]);
        p.push(110000, vec![2; PER_MS * 10]);
        let mut out = vec![0; PER_MS * 35];
        p.callback(&mut out);
        assert_eq!(&out[PER_MS * 25..], vec![2; PER_MS * 10]);
        assert!(p.wait(110000, Instant::now(), 0) <= Duration::from_millis(65));
        p.reset();
        assert_eq!(p.wait(110000, Instant::now(), 0), Duration::ZERO);
        p.callback(&mut out);
        assert!(out.iter().all(|v| *v == 0));
    }
    #[test]
    fn jitter_is_bounded_and_idle_resets_it() {
        let mut t = Timeline::default();
        let now = Instant::now();
        assert_eq!(t.compensation(1000, now), 0);
        assert_eq!(t.compensation(17000, now + Duration::from_millis(115)), 80);
        assert_eq!(t.compensation(33000, now + Duration::from_millis(116)), 79);
        assert_eq!(t.compensation(200000, now + Duration::from_millis(250)), 0);
    }
    #[test]
    fn bounded_slew_and_discontinuity() {
        let mut timeline = Timeline::default();
        let start = Instant::now();
        timeline.deadline(10000, start, start);
        let next = start + Duration::from_millis(16);
        assert_eq!(
            timeline.deadline(26000, next, next + Duration::from_millis(60)),
            next + Duration::from_micros(1500)
        );
        assert_eq!(timeline.deadline(500000, next, next), next);
    }
    #[test]
    fn stale_and_unrelated_timestamps_never_hold_video() {
        let mut p = Playout::default();
        p.push(1000000, vec![1; PER_MS * 30]);
        p.callback(&mut [0; 480]);
        assert_eq!(p.wait(3000000, Instant::now(), 0), Duration::ZERO);
        assert_eq!(
            p.wait(1000000, Instant::now() - Duration::from_secs(1), 0),
            Duration::ZERO
        );
    }
}

/// Slew presentation toward the audio clock without making a late audio
/// callback stall a full video queue. A new format starts a new timeline.
#[derive(Default)]
pub struct Timeline {
    previous: Option<(u64, Instant)>,
    input: Option<(u64, Instant)>,
    jitter_us: u64,
    extra_ms: u64,
}
impl Timeline {
    // Estimate excess arrival time over the capture interval. React to bursts
    // immediately but release the extra buffer slowly. Ignore idle intervals.
    pub fn compensation(&mut self, pts: u64, arrival: Instant) -> u64 {
        if let Some((prev, last)) = self.input.replace((pts, arrival)) {
            let interval = pts.saturating_sub(prev);
            if (1000..=50000).contains(&interval) {
                let elapsed = arrival.saturating_duration_since(last).as_micros() as u64;
                let late = elapsed.saturating_sub(interval).min(80_000);
                self.jitter_us = late.max(self.jitter_us.saturating_sub(interval / 100));
            } else {
                self.jitter_us = 0;
            }
        }
        let manual = VIDEO_DELAY_MS.load(Ordering::Relaxed);
        self.extra_ms = if manual == 0 {
            self.jitter_us / 1000
        } else {
            manual
        };
        self.extra_ms
    }

    pub fn deadline(&mut self, pts: u64, arrival: Instant, target: Instant) -> Instant {
        let mut due = target;
        if let Some((prev, last)) = self.previous {
            let delta = pts.saturating_sub(prev);
            if (1_000..=50_000).contains(&delta) {
                let predicted = last + Duration::from_micros(delta);
                let slew = Duration::from_micros((delta / 10).min(1_500));
                due = target.clamp(predicted - slew, predicted + slew);
            }
        }
        let limit = Duration::from_millis(65 + self.extra_ms);
        due = due.min(arrival + limit);
        self.previous = Some((pts, due));
        due
    }
}
