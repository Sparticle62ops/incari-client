//! The world query side: the chunk-level surface map, the block search over
//! loaded chunks, and the palette plus run-length encoding for a tight
//! inspect box. One chunk entry instead of 61 million blocks: the surface map
//! for render distance 12 is 625 cells, a few thousand tokens for the whole
//! view.

use crate::json::J;
use crate::schema::BlockPos;
use std::collections::BTreeMap;

/// Render distance 12 is 25x25 = 625 chunk entries; cap the ask there.
pub const SURFACE_MAP_MAX_RADIUS: u8 = 12;

#[derive(Debug, Clone, PartialEq)]
pub struct ChunkSurface {
    pub cx: i32,
    pub cz: i32,
    pub biome: String,
    pub surface_y: i32,
    pub water: bool,
    pub lava: bool,
    pub ice: bool,
    /// Visible surface structures: village roofs and paths, igloos, and so on.
    pub structures: Vec<String>,
}

impl ChunkSurface {
    pub fn to_j(&self) -> J {
        J::obj(vec![
            ("cx", J::n(self.cx as f64)),
            ("cz", J::n(self.cz as f64)),
            ("biome", J::s(self.biome.clone())),
            ("y", J::n(self.surface_y as f64)),
            ("water", J::b(self.water)),
            ("lava", J::b(self.lava)),
            ("ice", J::b(self.ice)),
            (
                "structures",
                J::Arr(self.structures.iter().map(|s| J::s(s.clone())).collect()),
            ),
        ])
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct BlockFind {
    pub id: String,
    pub pos: BlockPos,
}

/// One inspect box: a tight cube encoded as a palette plus run-length text,
/// so repeated air or stone collapses to one token like `4x20` (palette slot
/// 4, run of 0x20 = 32 cells, tokens comma-separated).
#[derive(Debug, Clone, PartialEq)]
pub struct BoxData {
    pub center: BlockPos,
    pub radius: u8,
    pub palette: Vec<String>,
    /// Flat x-major cell indices into the palette.
    pub cells: Vec<u8>,
}

impl BoxData {
    pub fn rle(&self) -> String {
        rle_encode(&self.cells)
    }
}

/// `4x20,1x5` = 32 cells of palette 4, then 5 cells of palette 1.
pub fn rle_encode(cells: &[u8]) -> String {
    let mut out = String::new();
    let mut i = 0;
    while i < cells.len() {
        let v = cells[i];
        let mut n = 1;
        while i + n < cells.len() && cells[i + n] == v {
            n += 1;
        }
        if !out.is_empty() {
            out.push(',');
        }
        out.push_str(&format!("{v:x}x{n:x}"));
        i += n;
    }
    out
}

pub fn rle_decode(s: &str) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    for tok in s.split(',') {
        let tok = tok.trim();
        if tok.is_empty() {
            continue;
        }
        let Some((idx, count)) = tok.split_once('x') else {
            return Err(format!("bad rle token '{tok}'"));
        };
        let idx = u8::from_str_radix(idx, 16).map_err(|_| format!("bad index in '{tok}'"))?;
        let count =
            usize::from_str_radix(count, 16).map_err(|_| format!("bad count in '{tok}'"))?;
        out.extend(std::iter::repeat_n(idx, count));
    }
    Ok(out)
}

/// What the client has indexed for the query commands. The Java side fills
/// it; the tests fill it with a mock world.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct WorldState {
    pub chunks: Vec<ChunkSurface>,
    pub blocks: Vec<BlockFind>,
    pub boxes: BTreeMap<(i32, i32, i32), BoxData>,
}

impl WorldState {
    /// Specific blocks inside loaded chunks: only the matching coordinates
    /// come back, never millions of air and stone.
    pub fn find_blocks(&self, ids: &[String], max: u32) -> Vec<&BlockFind> {
        self.blocks
            .iter()
            .filter(|b| ids.iter().any(|id| id == &b.id))
            .take(max as usize)
            .collect()
    }

    pub fn inspect(&self, center: BlockPos) -> Option<&BoxData> {
        self.boxes.get(&(center.x, center.y, center.z))
    }

    pub fn surface(&self, center_cx: i32, center_cz: i32, radius_chunks: u8) -> Vec<&ChunkSurface> {
        let r = radius_chunks.min(SURFACE_MAP_MAX_RADIUS) as i32;
        self.chunks
            .iter()
            .filter(|c| (c.cx - center_cx).abs() <= r && (c.cz - center_cz).abs() <= r)
            .collect()
    }
}

pub fn find_blocks_reply(matches: &[&BlockFind], total: usize) -> J {
    J::obj(vec![
        (
            "matches",
            J::Arr(
                matches
                    .iter()
                    .map(|b| {
                        J::obj(vec![
                            ("id", J::s(b.id.clone())),
                            ("x", J::n(b.pos.x as f64)),
                            ("y", J::n(b.pos.y as f64)),
                            ("z", J::n(b.pos.z as f64)),
                        ])
                    })
                    .collect(),
            ),
        ),
        ("total", J::n(total as f64)),
    ])
}

pub fn inspect_box_reply(b: &BoxData) -> J {
    J::obj(vec![
        (
            "center",
            J::obj(vec![
                ("x", J::n(b.center.x as f64)),
                ("y", J::n(b.center.y as f64)),
                ("z", J::n(b.center.z as f64)),
            ]),
        ),
        ("radius", J::n(b.radius as f64)),
        (
            "palette",
            J::Arr(b.palette.iter().map(|p| J::s(p.clone())).collect()),
        ),
        ("rle", J::s(b.rle())),
    ])
}

pub fn surface_map_reply(chunks: &[&ChunkSurface]) -> J {
    J::obj(vec![(
        "chunks",
        J::Arr(chunks.iter().map(|c| c.to_j()).collect()),
    )])
}

#[cfg(test)]
mod tests {
    use super::*;

    fn block_pos(x: i32, y: i32, z: i32) -> BlockPos {
        BlockPos { x, y, z }
    }

    #[test]
    fn rle_roundtrips_long_runs() {
        let cells = vec![0u8; 200];
        let text = rle_encode(&cells);
        assert_eq!(text, "0xc8", "200 = 0xc8 in one token");
        assert_eq!(rle_decode(&text).unwrap(), cells);
        let mixed = vec![4, 4, 4, 4, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 9];
        let text = rle_encode(&mixed);
        assert_eq!(text, "4x4,1x2,0xc,9x1");
        assert_eq!(rle_decode(&text).unwrap(), mixed);
        assert!(rle_decode("4x20 oops").is_err());
        assert!(rle_decode("zz").is_err());
    }

    #[test]
    fn find_blocks_returns_only_matches() {
        let w = WorldState {
            blocks: vec![
                BlockFind {
                    id: "chest".into(),
                    pos: block_pos(1, 64, 1),
                },
                BlockFind {
                    id: "oak_log".into(),
                    pos: block_pos(2, 65, 3),
                },
                BlockFind {
                    id: "chest".into(),
                    pos: block_pos(5, 64, 9),
                },
            ],
            ..WorldState::default()
        };
        let hits = w.find_blocks(&["chest".to_string()], 10);
        assert_eq!(hits.len(), 2);
        let hits = w.find_blocks(&["chest".to_string()], 1);
        assert_eq!(hits.len(), 1);
        assert!(w.find_blocks(&["diamond_ore".to_string()], 10).is_empty());
    }

    #[test]
    fn surface_map_filters_and_caps_radius() {
        let mut chunks = Vec::new();
        for x in -14..=14 {
            for z in -14..=14 {
                chunks.push(ChunkSurface {
                    cx: x,
                    cz: z,
                    biome: "plains".into(),
                    surface_y: 64,
                    water: false,
                    lava: false,
                    ice: false,
                    structures: vec![],
                });
            }
        }
        let w = WorldState {
            chunks,
            ..WorldState::default()
        };
        let hits = w.surface(0, 0, 2);
        assert_eq!(hits.len(), 25, "radius 2 = 5x5");
        // RD 12 asks for 25x25 = 625 entries, exactly the cap.
        let hits = w.surface(0, 0, 12);
        assert_eq!(hits.len(), 625);
        // Anything bigger clamps to the cap.
        let hits = w.surface(0, 0, 30);
        assert_eq!(hits.len(), 625);
        let reply = surface_map_reply(&hits);
        assert!(reply.to_json().contains("biome"));
    }

    #[test]
    fn inspect_box_replies_as_palette_plus_rle() {
        let b = BoxData {
            center: block_pos(10, 64, 10),
            radius: 8,
            palette: vec![
                "minecraft:air".into(),
                "minecraft:stone".into(),
                "minecraft:oak_planks".into(),
            ],
            cells: vec![0; 400],
        };
        let mut w = WorldState::default();
        w.boxes.insert((10, 64, 10), b);
        let found = w.inspect(block_pos(10, 64, 10)).unwrap();
        let reply = inspect_box_reply(found);
        let text = reply.to_json();
        assert!(
            text.contains("\"rle\":\"0x190\""),
            "400 = 0x190 in one token, got {text}"
        );
        assert!(w.inspect(block_pos(0, 0, 0)).is_none());
    }
}
