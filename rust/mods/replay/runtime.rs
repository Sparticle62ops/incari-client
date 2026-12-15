// Incari's Replay (features/replay) for the Rust build (ADR 0068, 0069, 0078): its module, settings
// and keys are the client's (`incari_core::modules`, the Java ids), and so is what it would write
// and read: the replay file's header, packet records and trailer (markers, camera path), the
// camera path's curve, and the clock a replay plays by, as `incari.features.replay` has them, so
// files would pass between the two builds. Recording and
// watching need Horizon to hand a mod the connection's bytes in every phase and to let one play a
// connection from a file: it has neither hook yet (rust/README.md). No game types: rust/lib.rs
// tests it.

/// The module's id, as the Java client's profiles name it.
pub const ID: &str = "replay";

/// "IRPL": a replay file's first four bytes.
pub const MAGIC: u32 = 0x4952_504C;

/// The file format's version; a newer one is refused.
pub const VERSION: u16 = 1;

/// Where the header's length is, written in when the recording ends.
pub const LENGTH_OFFSET: usize = 4 + 2 + 4;

/// A packet record in the (deflated) body.
const PACKET: u8 = 1;
/// The end record.
const END: u8 = 2;

/// One saved replay, as the storage limit sees it (Java's `ReplayStorage.Entry`, ADR 0080).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Stored {
    pub id: String,
    pub size: u64,
    /// When it was recorded: older ones go first.
    pub started_at: i64,
    /// Never deleted: named, marked, a path laid, the one just made, or the one being made.
    pub kept: bool,
}

/// The ids of `replays` to delete, oldest first, for the rest to take at most `limit` bytes; none
/// for a limit of 0 (no limit). Kept ones count but are never picked (Java's `ReplayStorage`).
pub fn to_delete(replays: &[Stored], limit: u64) -> Vec<String> {
    if limit == 0 {
        return Vec::new();
    }
    let mut total: u64 = replays.iter().map(|r| r.size).sum();
    let mut oldest_first: Vec<&Stored> = replays.iter().collect();
    oldest_first.sort_by(|a, b| {
        a.started_at
            .cmp(&b.started_at)
            .then_with(|| a.id.cmp(&b.id))
    });
    let mut picked = Vec::new();
    for replay in oldest_first {
        if total <= limit {
            break;
        }
        if !replay.kept {
            picked.push(replay.id.clone());
            total -= replay.size;
        }
    }
    picked
}

/// Which stage of the connection a packet came in.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Phase {
    Login,
    Configuration,
    Play,
}

impl Phase {
    /// How the file writes it.
    pub fn code(self) -> u8 {
        match self {
            Phase::Login => 0,
            Phase::Configuration => 1,
            Phase::Play => 2,
        }
    }

    /// The phase written as `code`.
    pub fn of(code: u8) -> Option<Phase> {
        match code {
            0 => Some(Phase::Login),
            1 => Some(Phase::Configuration),
            2 => Some(Phase::Play),
            _ => None,
        }
    }
}

/// What a replay file says about itself (Java's `ReplayHeader`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Header {
    pub protocol: i32,
    /// 0 while recording, and in a file never finished.
    pub length_millis: u32,
    pub started_at: i64,
    pub title: String,
    pub game_version: String,
    pub player: String,
}

/// Why a file can't be read, in the words the replay list shows.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Problem {
    NotAReplay,
    Newer,
    Damaged(&'static str),
    CutOff,
}

impl Problem {
    pub fn message(&self) -> &'static str {
        match self {
            Problem::NotAReplay => "Not a replay file",
            Problem::Newer => "Made by a newer Incari",
            Problem::Damaged(what) => what,
            Problem::CutOff => "Cut off",
        }
    }
}

impl Header {
    /// The header's bytes, as Java's `DataOutput` writes them (big-endian, modified UTF-8).
    pub fn encode(&self) -> Vec<u8> {
        let mut out = Vec::with_capacity(64);
        out.extend_from_slice(&MAGIC.to_be_bytes());
        out.extend_from_slice(&VERSION.to_be_bytes());
        out.extend_from_slice(&self.protocol.to_be_bytes());
        out.extend_from_slice(&self.length_millis.to_be_bytes());
        out.extend_from_slice(&self.started_at.to_be_bytes());
        for text in [&self.title, &self.game_version, &self.player] {
            write_utf(&mut out, &clip(text));
        }
        out
    }

    /// Reads a header from the start of `bytes`: it and how many bytes it took.
    pub fn decode(bytes: &[u8]) -> Result<(Header, usize), Problem> {
        let mut at = 0;
        let magic = u32::from_be_bytes(take(bytes, &mut at)?);
        if magic != MAGIC {
            return Err(Problem::NotAReplay);
        }
        let version = u16::from_be_bytes(take(bytes, &mut at)?);
        if version > VERSION {
            return Err(Problem::Newer);
        }
        let protocol = i32::from_be_bytes(take(bytes, &mut at)?);
        let length_millis = u32::from_be_bytes(take(bytes, &mut at)?);
        let started_at = i64::from_be_bytes(take(bytes, &mut at)?);
        let title = read_utf(bytes, &mut at)?;
        let game_version = read_utf(bytes, &mut at)?;
        let player = read_utf(bytes, &mut at)?;
        Ok((
            Header {
                protocol,
                length_millis,
                started_at,
                title,
                game_version,
                player,
            },
            at,
        ))
    }

    /// Whether the recording ended properly, so its length is known.
    pub fn finished(&self) -> bool {
        self.length_millis > 0
    }
}

fn clip(text: &str) -> String {
    // Java clips at 200 UTF-16 units; titles are short, so characters are close enough.
    text.chars().take(200).collect()
}

fn take<const N: usize>(bytes: &[u8], at: &mut usize) -> Result<[u8; N], Problem> {
    let end = *at + N;
    let slice = bytes.get(*at..end).ok_or(Problem::CutOff)?;
    *at = end;
    let mut out = [0; N];
    out.copy_from_slice(slice);
    Ok(out)
}

/// Java's modified UTF-8: UTF-16 units, NUL as two bytes, a u16 length first.
fn write_utf(out: &mut Vec<u8>, text: &str) {
    let mut body = Vec::with_capacity(text.len());
    for unit in text.encode_utf16() {
        match unit {
            0x0001..=0x007F => body.push(unit as u8),
            0x0000 | 0x0080..=0x07FF => {
                body.push(0xC0 | (unit >> 6) as u8);
                body.push(0x80 | (unit & 0x3F) as u8);
            }
            _ => {
                body.push(0xE0 | (unit >> 12) as u8);
                body.push(0x80 | ((unit >> 6) & 0x3F) as u8);
                body.push(0x80 | (unit & 0x3F) as u8);
            }
        }
    }
    out.extend_from_slice(&(body.len() as u16).to_be_bytes());
    out.extend_from_slice(&body);
}

fn read_utf(bytes: &[u8], at: &mut usize) -> Result<String, Problem> {
    let length = u16::from_be_bytes(take(bytes, at)?) as usize;
    let body = bytes.get(*at..*at + length).ok_or(Problem::CutOff)?;
    *at += length;
    let mut units = Vec::with_capacity(length);
    let mut i = 0;
    while i < body.len() {
        let b = body[i];
        let (unit, size) = if b & 0x80 == 0 {
            (b as u16, 1)
        } else if b & 0xE0 == 0xC0 && i + 1 < body.len() {
            (((b as u16 & 0x1F) << 6) | (body[i + 1] as u16 & 0x3F), 2)
        } else if b & 0xF0 == 0xE0 && i + 2 < body.len() {
            (
                ((b as u16 & 0x0F) << 12)
                    | ((body[i + 1] as u16 & 0x3F) << 6)
                    | (body[i + 2] as u16 & 0x3F),
                3,
            )
        } else {
            return Err(Problem::Damaged("Damaged replay (a name)"));
        };
        units.push(unit);
        i += size;
    }
    Ok(String::from_utf16_lossy(&units))
}

/// One record of the (inflated) body.
#[derive(Debug, PartialEq, Eq)]
pub enum Record<'a> {
    /// A packet `delta` milliseconds after the one before.
    Packet {
        delta: u32,
        phase: Phase,
        bytes: &'a [u8],
    },
    /// The end, at `length` milliseconds.
    End { length: u32 },
}

/// Appends a packet record to `out`.
pub fn write_packet(out: &mut Vec<u8>, delta: u32, phase: Phase, bytes: &[u8]) {
    out.push(PACKET);
    write_varint(out, delta.min(i32::MAX as u32));
    out.push(phase.code());
    write_varint(out, bytes.len() as u32);
    out.extend_from_slice(bytes);
}

/// Appends the end record.
pub fn write_end(out: &mut Vec<u8>, length: u32) {
    out.push(END);
    write_varint(out, length.min(i32::MAX as u32));
}

/// Reads the record at `at` in `body`, moving `at` past it. None at the end of what's there (a file
/// cut off ends there too).
pub fn read_record<'a>(body: &'a [u8], at: &mut usize) -> Result<Option<Record<'a>>, Problem> {
    let Some(&kind) = body.get(*at) else {
        return Ok(None);
    };
    let mut i = *at + 1;
    let record = match kind {
        END => match read_varint(body, &mut i) {
            Some(length) => Record::End { length },
            None => return Ok(None),
        },
        PACKET => {
            let Some(delta) = read_varint(body, &mut i) else {
                return Ok(None);
            };
            let Some(&code) = body.get(i) else {
                return Ok(None);
            };
            i += 1;
            let phase = Phase::of(code).ok_or(Problem::Damaged("Damaged replay (phase)"))?;
            let Some(size) = read_varint(body, &mut i) else {
                return Ok(None);
            };
            if size > 1 << 24 {
                return Err(Problem::Damaged("Damaged replay (a packet too big)"));
            }
            let Some(bytes) = body.get(i..i + size as usize) else {
                return Ok(None);
            };
            i += size as usize;
            Record::Packet {
                delta,
                phase,
                bytes,
            }
        }
        _ => return Err(Problem::Damaged("Damaged replay (record)")),
    };
    *at = i;
    Ok(Some(record))
}

fn write_varint(out: &mut Vec<u8>, value: u32) {
    let mut rest = value;
    while rest & !0x7F != 0 {
        out.push((rest & 0x7F) as u8 | 0x80);
        rest >>= 7;
    }
    out.push(rest as u8);
}

fn read_varint(bytes: &[u8], at: &mut usize) -> Option<u32> {
    let mut value = 0u32;
    for shift in (0..35).step_by(7) {
        let b = *bytes.get(*at)?;
        *at += 1;
        value |= ((b & 0x7F) as u32) << shift;
        if b & 0x80 == 0 {
            return Some(value);
        }
    }
    None
}

/// The speeds Faster and Slower step through.
pub const SPEEDS: [f32; 6] = [0.25, 0.5, 1.0, 2.0, 4.0, 8.0];

/// The next speed from `speed`, up or down (Java's `ReplayClock.step`).
pub fn step(speed: f32, up: bool) -> f32 {
    if up {
        SPEEDS
            .iter()
            .copied()
            .find(|s| *s > speed + 1e-3)
            .unwrap_or(SPEEDS[SPEEDS.len() - 1])
    } else {
        SPEEDS
            .iter()
            .rev()
            .copied()
            .find(|s| *s < speed - 1e-3)
            .unwrap_or(SPEEDS[0])
    }
}

/// Where a replay being watched is (Java's `ReplayClock`): time runs with the real one times the
/// speed unless paused; a jump forward holds at its target until caught up; a jump back means
/// playing again from the start.
#[derive(Clone, Debug)]
pub struct Clock {
    position: f64,
    speed: f32,
    paused: bool,
    length: u64,
    target: Option<u64>,
    heard: u64,
    /// A camera path's rate while it sets the time (`drive`), else None.
    driven: Option<f32>,
}

impl Default for Clock {
    fn default() -> Self {
        Clock {
            position: 0.0,
            speed: 1.0,
            paused: false,
            length: 0,
            target: None,
            heard: 0,
            driven: None,
        }
    }
}

impl Clock {
    pub fn start(&mut self, length: u64) {
        self.driven = None;
        self.position = 0.0;
        self.heard = 0;
        self.target = None;
        self.paused = false;
        self.length = length;
    }

    pub fn know_length(&mut self, length: u64) {
        self.length = length;
        if length > 0 && self.position > length as f64 {
            self.position = length as f64;
        }
    }

    pub fn length(&self) -> u64 {
        self.length
    }

    pub fn position(&self) -> u64 {
        self.target.unwrap_or(self.position as u64)
    }

    pub fn paused(&self) -> bool {
        self.paused
    }

    pub fn set_paused(&mut self, paused: bool) {
        self.paused = paused;
    }

    pub fn speed(&self) -> f32 {
        self.speed
    }

    pub fn set_speed(&mut self, speed: f32) {
        self.speed = speed.clamp(SPEEDS[0], SPEEDS[SPEEDS.len() - 1]);
    }

    pub fn seeking(&self) -> bool {
        self.target.is_some()
    }

    /// Jumps to `millis`; true if that's back, and the caller plays again from the start.
    pub fn seek(&mut self, millis: u64) -> bool {
        let to = if self.length > 0 {
            millis.min(self.length)
        } else {
            millis
        };
        if to < self.heard {
            return true;
        }
        self.target = Some(to);
        false
    }

    pub fn restart_at(&mut self, millis: u64) {
        self.position = 0.0;
        self.heard = 0;
        self.target = Some(millis);
    }

    /// How fast the world moves: the speed, or a camera path's rate while it sets the time.
    pub fn rate(&self) -> f32 {
        self.driven.unwrap_or(self.speed)
    }

    /// A camera path sets the time to `millis`, moving at `rate`; it never goes back.
    pub fn drive(&mut self, millis: u64, rate: f32) {
        self.driven = Some(rate.max(0.0));
        self.paused = false;
        let to = if self.length > 0 {
            millis.min(self.length)
        } else {
            millis
        };
        let to = to.max(self.heard);
        if self.target.is_none() {
            self.position = self.position.max(to as f64);
        }
    }

    pub fn stop_driving(&mut self) {
        self.driven = None;
    }

    /// Moves on by `real` milliseconds and says up to when packets are due.
    pub fn advance(&mut self, real: u64) -> u64 {
        if self.target.is_none() && !self.paused && self.driven.is_none() {
            self.position += real as f64 * self.speed as f64;
            if self.length > 0 && self.position >= self.length as f64 {
                self.position = self.length as f64;
                self.paused = true;
            }
        }
        self.due()
    }

    pub fn due(&self) -> u64 {
        self.target.unwrap_or(self.position as u64)
    }

    pub fn heard(&mut self, millis: u64) {
        self.heard = self.heard.max(millis);
        if let Some(target) = self.target
            && self.heard >= target
        {
            self.position = target as f64;
            self.target = None;
        }
    }

    pub fn ran_out(&mut self) {
        if self.target.is_some() {
            self.position = self.heard as f64;
            self.target = None;
        }
        if self.length == 0 {
            self.length = self.heard;
        }
    }
}

/// "IRPX": a trailer's last four bytes (Java's `ReplayExtras`).
pub const EXTRAS_MAGIC: u32 = 0x4952_5058;

/// A camera keyframe: where the camera is `at` milliseconds into the path (Java's
/// `CameraPath.Place`).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Place {
    pub at: u64,
    pub x: f64,
    pub y: f64,
    pub z: f64,
    pub yaw: f32,
    pub pitch: f32,
    pub roll: f32,
}

/// A time keyframe: the replay's moment `replay` shown `at` milliseconds into the path.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct TimeKey {
    pub at: u64,
    pub replay: u64,
}

/// A camera path (Java's `CameraPath`): the camera curves (or goes straight) through its camera
/// keyframes, and the replay's time moves evenly between its time keyframes.
#[derive(Clone, Debug, PartialEq)]
pub struct CameraPath {
    places: Vec<Place>,
    times: Vec<TimeKey>,
    pub smooth: bool,
}

impl Default for CameraPath {
    fn default() -> Self {
        CameraPath {
            places: Vec::new(),
            times: Vec::new(),
            smooth: true,
        }
    }
}

fn wrap(degrees: f64) -> f64 {
    let d = degrees % 360.0;
    if d >= 180.0 {
        d - 360.0
    } else if d < -180.0 {
        d + 360.0
    } else {
        d
    }
}

impl CameraPath {
    pub fn places(&self) -> &[Place] {
        &self.places
    }

    pub fn times(&self) -> &[TimeKey] {
        &self.times
    }

    /// Adds a camera keyframe, replacing one at the same time.
    pub fn put_place(&mut self, place: Place) {
        self.places.retain(|p| p.at != place.at);
        let i = self.places.partition_point(|p| p.at < place.at);
        self.places.insert(i, place);
    }

    /// Adds a time keyframe, replacing one at the same time.
    pub fn put_time(&mut self, key: TimeKey) {
        self.times.retain(|t| t.at != key.at);
        let i = self.times.partition_point(|t| t.at < key.at);
        self.times.insert(i, key);
    }

    /// How long it plays: to its last keyframe.
    pub fn length(&self) -> u64 {
        let places = self.places.last().map_or(0, |p| p.at);
        places.max(self.times.last().map_or(0, |t| t.at))
    }

    /// Why it can't play, in the player's language, or None.
    pub fn problem(&self) -> Option<std::rc::Rc<str>> {
        if self.places.len() < 2 {
            return Some(incari_core::lang::tr("Add at least two camera keyframes."));
        }
        if self.times.windows(2).any(|w| w[1].replay < w[0].replay) {
            return Some(incari_core::lang::tr(
                "Time keyframes go back in the replay: it only plays forward.",
            ));
        }
        None
    }

    /// Yaw, pitch and roll of each keyframe, yaw and roll turned the short way from the last.
    fn angles(&self) -> Vec<[f64; 3]> {
        let mut out: Vec<[f64; 3]> = Vec::with_capacity(self.places.len());
        for place in &self.places {
            let (yaw, pitch, roll) = (place.yaw as f64, place.pitch as f64, place.roll as f64);
            match out.last() {
                None => out.push([yaw, pitch, roll]),
                Some(last) => out.push([
                    last[0] + wrap(yaw - last[0]),
                    pitch,
                    last[2] + wrap(roll - last[2]),
                ]),
            }
        }
        out
    }

    fn value(&self, angles: &[[f64; 3]], i: usize, c: usize) -> f64 {
        let place = &self.places[i];
        match c {
            0 => place.x,
            1 => place.y,
            2 => place.z,
            _ => angles[i][c - 3],
        }
    }

    /// Where the camera is at `at`: x, y, z, yaw, pitch, roll; None with no camera keyframes.
    pub fn pose(&self, at: f64) -> Option<[f64; 6]> {
        let n = self.places.len();
        if n == 0 {
            return None;
        }
        let angles = self.angles();
        let mut out = [0.0; 6];
        let fixed = if n == 1 || at <= self.places[0].at as f64 {
            Some(0)
        } else if at >= self.places[n - 1].at as f64 {
            Some(n - 1)
        } else {
            None
        };
        if let Some(i) = fixed {
            for (c, v) in out.iter_mut().enumerate() {
                *v = self.value(&angles, i, c);
            }
            return Some(out);
        }
        let i = self.places.partition_point(|p| (p.at as f64) < at) - 1;
        let (a, b) = (&self.places[i], &self.places[i + 1]);
        let span = ((b.at - a.at) as f64).max(1.0);
        let s = (at - a.at as f64) / span;
        let slope = |k: usize, c: usize| -> f64 {
            if k == 0 || k == n - 1 {
                return 0.0;
            }
            let dt = (self.places[k + 1].at - self.places[k - 1].at) as f64;
            if dt <= 0.0 {
                0.0
            } else {
                (self.value(&angles, k + 1, c) - self.value(&angles, k - 1, c)) / dt
            }
        };
        for (c, v) in out.iter_mut().enumerate() {
            let from = self.value(&angles, i, c);
            let to = self.value(&angles, i + 1, c);
            *v = if self.smooth {
                let (m0, m1) = (slope(i, c) * span, slope(i + 1, c) * span);
                let (s2, s3) = (s * s, s * s * s);
                (2.0 * s3 - 3.0 * s2 + 1.0) * from
                    + (s3 - 2.0 * s2 + s) * m0
                    + (-2.0 * s3 + 3.0 * s2) * to
                    + (s3 - s2) * m1
            } else {
                from + (to - from) * s
            };
        }
        Some(out)
    }

    /// The replay's time at `at`; None with no time keyframes (it plays on at its own pace).
    pub fn replay_time(&self, at: f64) -> Option<u64> {
        let n = self.times.len();
        let first = self.times.first()?;
        if n == 1 || at <= first.at as f64 {
            return Some(first.replay);
        }
        let last = self.times[n - 1];
        if at >= last.at as f64 {
            return Some(last.replay);
        }
        let i = self.times.partition_point(|t| (t.at as f64) < at) - 1;
        let (a, b) = (self.times[i], self.times[i + 1]);
        let s = (at - a.at as f64) / ((b.at - a.at) as f64).max(1.0);
        Some((a.replay as f64 + (b.replay as f64 - a.replay as f64) * s).round() as u64)
    }

    /// How fast the replay moves at `at`: 0 outside the time keyframes and between equal ones.
    pub fn rate(&self, at: f64) -> f32 {
        let n = self.times.len();
        if n < 2 || at < self.times[0].at as f64 || at >= self.times[n - 1].at as f64 {
            return 0.0;
        }
        let i = self.times.partition_point(|t| (t.at as f64) <= at) - 1;
        let (a, b) = (self.times[i], self.times[i + 1]);
        ((b.replay as f64 - a.replay as f64) / ((b.at - a.at) as f64).max(1.0)) as f32
    }
}

/// A marker (Java's `ReplayExtras.Marker`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Marker {
    pub at: u64,
    pub name: String,
}

/// What a replay holds after its packets (Java's `ReplayExtras`): a name, markers, the camera path
/// and the players hidden while watching.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Extras {
    pub name: String,
    pub markers: Vec<Marker>,
    pub path: CameraPath,
    pub hidden: Vec<(i64, i64)>,
}

/// Where a file's packets end: its length, or where its trailer starts.
pub fn body_end(file: &[u8]) -> Result<usize, Problem> {
    let n = file.len();
    if n < LENGTH_OFFSET + 4 + 8 {
        return Ok(n);
    }
    let size = u32::from_be_bytes(file[n - 8..n - 4].try_into().unwrap()) as usize;
    let magic = u32::from_be_bytes(file[n - 4..].try_into().unwrap());
    if magic != EXTRAS_MAGIC {
        return Ok(n);
    }
    if size > 4 * 1024 * 1024 || size > n - 8 - LENGTH_OFFSET {
        return Err(Problem::Damaged("Damaged replay (its markers and path)"));
    }
    Ok(n - 8 - size)
}

fn ms(value: u64) -> i32 {
    value.min(i32::MAX as u64) as i32
}

impl Extras {
    pub fn is_empty(&self) -> bool {
        self.name.is_empty()
            && self.markers.is_empty()
            && self.path.places.is_empty()
            && self.path.times.is_empty()
            && self.hidden.is_empty()
    }

    /// The trailer's bytes, with its length and magic after (what's appended to the packets).
    pub fn encode(&self) -> Vec<u8> {
        let mut out = vec![1u8];
        write_utf(&mut out, &clip(&self.name));
        out.extend_from_slice(&(self.markers.len() as i32).to_be_bytes());
        for marker in &self.markers {
            out.extend_from_slice(&ms(marker.at).to_be_bytes());
            write_utf(&mut out, &clip(&marker.name));
        }
        out.push(self.path.smooth as u8);
        out.extend_from_slice(&(self.path.places.len() as i32).to_be_bytes());
        for p in &self.path.places {
            out.extend_from_slice(&ms(p.at).to_be_bytes());
            for v in [p.x, p.y, p.z] {
                out.extend_from_slice(&v.to_be_bytes());
            }
            for v in [p.yaw, p.pitch, p.roll] {
                out.extend_from_slice(&v.to_be_bytes());
            }
        }
        out.extend_from_slice(&(self.path.times.len() as i32).to_be_bytes());
        for t in &self.path.times {
            out.extend_from_slice(&ms(t.at).to_be_bytes());
            out.extend_from_slice(&ms(t.replay).to_be_bytes());
        }
        out.extend_from_slice(&(self.hidden.len() as i32).to_be_bytes());
        for (most, least) in &self.hidden {
            out.extend_from_slice(&most.to_be_bytes());
            out.extend_from_slice(&least.to_be_bytes());
        }
        let size = out.len() as u32;
        out.extend_from_slice(&size.to_be_bytes());
        out.extend_from_slice(&EXTRAS_MAGIC.to_be_bytes());
        out
    }

    /// Reads a whole file's trailer; empty extras if it has none.
    pub fn decode(file: &[u8]) -> Result<Extras, Problem> {
        let end = body_end(file)?;
        let mut extras = Extras {
            path: CameraPath::default(),
            ..Extras::default()
        };
        if end == file.len() {
            return Ok(extras);
        }
        let bytes = &file[end..file.len() - 8];
        let damaged = Problem::Damaged("Damaged replay (its markers and path)");
        let mut at = 0;
        let [version] = take::<1>(bytes, &mut at).map_err(|_| damaged.clone())?;
        if version > 1 {
            return Err(Problem::Newer);
        }
        let count = |bytes: &[u8], at: &mut usize| -> Result<usize, Problem> {
            let n = i32::from_be_bytes(take(bytes, at)?);
            if !(0..=100_000).contains(&n) {
                return Err(Problem::Damaged("Damaged replay (its markers and path)"));
            }
            Ok(n as usize)
        };
        let read = |at: &mut usize, extras: &mut Extras| -> Result<(), Problem> {
            extras.name = read_utf(bytes, at)?;
            for _ in 0..count(bytes, at)? {
                let at_ms = i32::from_be_bytes(take(bytes, at)?).max(0) as u64;
                let name = read_utf(bytes, at)?;
                extras.markers.push(Marker { at: at_ms, name });
            }
            let [smooth] = take::<1>(bytes, at)?;
            extras.path.smooth = smooth != 0;
            for _ in 0..count(bytes, at)? {
                let at_ms = i32::from_be_bytes(take(bytes, at)?).max(0) as u64;
                let x = f64::from_be_bytes(take(bytes, at)?);
                let y = f64::from_be_bytes(take(bytes, at)?);
                let z = f64::from_be_bytes(take(bytes, at)?);
                let yaw = f32::from_be_bytes(take(bytes, at)?);
                let pitch = f32::from_be_bytes(take(bytes, at)?);
                let roll = f32::from_be_bytes(take(bytes, at)?);
                extras.path.put_place(Place {
                    at: at_ms,
                    x,
                    y,
                    z,
                    yaw,
                    pitch,
                    roll,
                });
            }
            for _ in 0..count(bytes, at)? {
                let at_ms = i32::from_be_bytes(take(bytes, at)?).max(0) as u64;
                let replay = i32::from_be_bytes(take(bytes, at)?).max(0) as u64;
                extras.path.put_time(TimeKey { at: at_ms, replay });
            }
            for _ in 0..count(bytes, at)? {
                let most = i64::from_be_bytes(take(bytes, at)?);
                let least = i64::from_be_bytes(take(bytes, at)?);
                extras.hidden.push((most, least));
            }
            Ok(())
        };
        read(&mut at, &mut extras).map_err(|_| damaged)?;
        extras.markers.sort_by_key(|m| m.at);
        Ok(extras)
    }
}

/// "0:07", "12:34", "1:02:03".
pub fn format_time(millis: u64) -> String {
    let seconds = millis / 1000;
    let (hours, minutes, rest) = (seconds / 3600, seconds / 60 % 60, seconds % 60);
    if hours > 0 {
        format!("{hours}:{minutes:02}:{rest:02}")
    } else {
        format!("{minutes}:{rest:02}")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn header() -> Header {
        Header {
            protocol: 775,
            length_millis: 0,
            started_at: 1_765_000_000_000,
            title: "play.example.net".into(),
            game_version: "1.21.11".into(),
            player: "Steve".into(),
        }
    }

    fn stored(id: &str, megabytes: u64, started_at: i64, kept: bool) -> Stored {
        Stored {
            id: id.to_string(),
            size: megabytes << 20,
            started_at,
            kept,
        }
    }

    #[test]
    fn the_oldest_replays_go_until_the_rest_fit() {
        let replays = [
            stored("new", 40, 300, false),
            stored("old", 30, 100, false),
            stored("middle", 30, 200, false),
        ];
        assert_eq!(to_delete(&replays, 50 << 20), vec!["old", "middle"]);
        assert_eq!(to_delete(&replays, 70 << 20), vec!["old"]);
        assert!(to_delete(&replays, 100 << 20).is_empty());
    }

    #[test]
    fn kept_replays_stay_and_still_count() {
        let replays = [
            stored("named", 60, 100, true),
            stored("plain", 30, 200, false),
            stored("made", 30, 300, true),
        ];
        assert_eq!(to_delete(&replays, 50 << 20), vec!["plain"]);
        assert!(to_delete(&[stored("a", 900, 1, false)], 0).is_empty());
    }

    #[test]
    fn the_header_reads_back_and_its_length_is_at_its_offset() {
        let mut bytes = header().encode();
        bytes[LENGTH_OFFSET..LENGTH_OFFSET + 4].copy_from_slice(&12_345u32.to_be_bytes());
        let (read, used) = Header::decode(&bytes).unwrap();
        assert_eq!(used, bytes.len());
        assert_eq!(read.length_millis, 12_345);
        assert!(read.finished());
        assert_eq!(read.title, "play.example.net");
    }

    #[test]
    fn the_header_is_javas_data_output() {
        let bytes = header().encode();
        assert_eq!(&bytes[..4], b"IRPL");
        assert_eq!(&bytes[4..6], &[0, 1]);
        // writeUTF: a u16 length, then the bytes.
        assert_eq!(&bytes[22..24], &[0, 16]);
        let mut odd = header();
        odd.player = "a\0é".into();
        let (read, _) = Header::decode(&odd.encode()).unwrap();
        assert_eq!(read.player, "a\0é");
    }

    #[test]
    fn refuses_what_isnt_a_replay_or_is_newer() {
        assert_eq!(
            Header::decode(b"PK\x03\x04\0\0\0\0").unwrap_err(),
            Problem::NotAReplay
        );
        let mut newer = header().encode();
        newer[5] = 2;
        assert_eq!(
            Header::decode(&newer).unwrap_err().message(),
            "Made by a newer Incari"
        );
    }

    #[test]
    fn records_read_back_in_order() {
        let mut body = Vec::new();
        write_packet(&mut body, 0, Phase::Login, &[1, 2, 3]);
        write_packet(&mut body, 300, Phase::Play, &[7; 200]);
        write_end(&mut body, 6_000);
        let mut at = 0;
        assert_eq!(
            read_record(&body, &mut at).unwrap(),
            Some(Record::Packet {
                delta: 0,
                phase: Phase::Login,
                bytes: &[1, 2, 3]
            })
        );
        match read_record(&body, &mut at).unwrap() {
            Some(Record::Packet {
                delta,
                phase,
                bytes,
            }) => {
                assert_eq!((delta, phase, bytes.len()), (300, Phase::Play, 200));
            }
            other => panic!("{other:?}"),
        }
        assert_eq!(
            read_record(&body, &mut at).unwrap(),
            Some(Record::End { length: 6_000 })
        );
        assert_eq!(read_record(&body, &mut at).unwrap(), None);
    }

    #[test]
    fn a_cut_off_record_ends_the_replay() {
        let mut body = Vec::new();
        write_packet(&mut body, 10, Phase::Play, &[1, 2, 3, 4]);
        body.truncate(body.len() - 2);
        let mut at = 0;
        assert_eq!(read_record(&body, &mut at).unwrap(), None);
        assert_eq!(at, 0);
    }

    #[test]
    fn the_clock_runs_pauses_and_jumps_as_javas() {
        let mut clock = Clock::default();
        clock.start(60_000);
        assert_eq!(clock.advance(1_000), 1_000);
        clock.set_speed(2.0);
        assert_eq!(clock.advance(1_000), 3_000);
        clock.set_paused(true);
        assert_eq!(clock.advance(5_000), 3_000);
        clock.set_paused(false);
        clock.heard(3_000);
        assert!(!clock.seek(30_000));
        assert_eq!(clock.advance(1_000), 30_000);
        clock.heard(30_000);
        assert!(!clock.seeking());
        assert!(clock.seek(5_000), "back: from the start again");
        clock.restart_at(5_000);
        clock.heard(5_000);
        assert_eq!(clock.position(), 5_000);
    }

    #[test]
    fn the_clock_pauses_at_the_end_and_learns_an_unknown_length() {
        let mut clock = Clock::default();
        clock.start(2_000);
        assert_eq!(clock.advance(9_000), 2_000);
        assert!(clock.paused());
        let mut open = Clock::default();
        open.start(0);
        open.seek(50_000);
        open.heard(12_000);
        open.ran_out();
        assert_eq!((open.position(), open.length()), (12_000, 12_000));
    }

    #[test]
    fn speeds_and_times_read_as_javas() {
        assert_eq!(step(1.0, true), 2.0);
        assert_eq!(step(8.0, true), 8.0);
        assert_eq!(step(0.25, false), 0.25);
        assert_eq!(step(1.0, false), 0.5);
        assert_eq!(format_time(7_900), "0:07");
        assert_eq!(format_time(754_000), "12:34");
        assert_eq!(format_time(3_723_000), "1:02:03");
    }

    #[test]
    fn the_clock_follows_a_camera_path_and_never_goes_back() {
        let mut clock = Clock::default();
        clock.start(60_000);
        clock.drive(5_000, 2.0);
        assert_eq!(clock.rate(), 2.0);
        assert_eq!(clock.advance(1_000), 5_000);
        clock.heard(5_000);
        clock.drive(3_000, 0.0);
        assert_eq!(clock.position(), 5_000);
        clock.stop_driving();
        assert_eq!(clock.advance(1_000), 6_000);
        assert_eq!(step(4.0, true), 8.0);
    }

    fn place(at: u64, x: f64, yaw: f32) -> Place {
        Place {
            at,
            x,
            y: 64.0,
            z: 0.0,
            yaw,
            pitch: 0.0,
            roll: 0.0,
        }
    }

    #[test]
    fn camera_paths_pass_through_keyframes_ease_and_turn_the_short_way() {
        let mut path = CameraPath::default();
        assert_eq!(
            path.problem().as_deref(),
            Some("Add at least two camera keyframes.")
        );
        path.put_place(place(0, 0.0, 170.0));
        path.put_place(place(1_000, 10.0, -170.0));
        assert_eq!(path.problem(), None);
        assert_eq!(path.pose(1_000.0).unwrap()[0], 10.0);
        let eased = path.pose(250.0).unwrap();
        assert!(eased[0] > 0.0 && eased[0] < 2.5);
        path.smooth = false;
        let even = path.pose(500.0).unwrap();
        assert!((even[0] - 5.0).abs() < 1e-9);
        assert!((even[3] - 180.0).abs() < 1e-6);
    }

    #[test]
    fn time_keyframes_move_the_replay_evenly() {
        let mut path = CameraPath::default();
        assert_eq!(path.replay_time(0.0), None);
        path.put_time(TimeKey {
            at: 0,
            replay: 10_000,
        });
        path.put_time(TimeKey {
            at: 2_000,
            replay: 14_000,
        });
        path.put_time(TimeKey {
            at: 4_000,
            replay: 14_000,
        });
        assert_eq!(path.replay_time(1_000.0), Some(12_000));
        assert_eq!(path.rate(1_000.0), 2.0);
        assert_eq!(path.rate(3_000.0), 0.0);
        path.put_time(TimeKey {
            at: 5_000,
            replay: 1_000,
        });
        path.put_place(place(0, 0.0, 0.0));
        path.put_place(place(1, 0.0, 0.0));
        assert!(path.problem().unwrap().contains("back"));
    }

    #[test]
    fn the_trailer_reads_back_and_marks_where_packets_end() {
        let mut file = header().encode();
        file.extend_from_slice(&[9, 9, 9, 9]);
        assert_eq!(body_end(&file).unwrap(), file.len());
        assert!(Extras::decode(&file).unwrap().is_empty());
        let packets = file.len();
        let mut extras = Extras {
            name: "The final fight".into(),
            markers: vec![Marker {
                at: 900,
                name: "Win".into(),
            }],
            path: CameraPath::default(),
            hidden: vec![(1, 2)],
        };
        extras.path.smooth = false;
        extras.path.put_place(Place {
            at: 0,
            x: 1.5,
            y: 64.0,
            z: -3.0,
            yaw: 90.0,
            pitch: 10.0,
            roll: 5.0,
        });
        extras.path.put_time(TimeKey { at: 0, replay: 200 });
        file.extend_from_slice(&extras.encode());
        assert_eq!(body_end(&file).unwrap(), packets);
        assert_eq!(Extras::decode(&file).unwrap(), extras);
    }
}
