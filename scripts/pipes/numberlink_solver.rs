// numberlink_solver - Number Link Solver based on ZDD.
//
// Ported from the C++ solver (Copyright (C) 2011 Kentaro Imajo / Twitter: imos).
//
// This program uses special ordered cell keys. From the upper-left-most cell
// to bottom-right-most cell, it traces every cell with diagonal lines from
// upper-right to bottom-left. For 4x4 table, we use the order that is denoted
// in the following table.
//   00 01 03 06
//   02 04 07 10
//   05 08 11 13
//   09 12 14 15
//
// This program inputs some datasets from the standard input. Each dataset
// should have `width' and `height' in this order with a space delimiter in
// the first line, and each of the following height lines should have width
// integers. Zeroes represent blank cells, negative one (-1) represents holes,
// and one or more represent themselves. For the NumberLink problem (the left
// figure), you should use the input (the right figure).
//
//   +---+---+---+---+  Standard Input:
//   | 1           2 |  4 3
//   +   +   +   +   +  1 0 0 2
//   |     3   1     |  0 3 1 0
//   +   +   +   +   +  3 2 0 0
//   | 3   2         |
//   +---+---+---+---+

#![forbid(unsafe_code)]

use std::collections::HashMap;
use std::env;
use std::io::{self, BufWriter, Read, Write};
use std::process;

type CellNumber = i8;
type CellKey = i16;
type Distance = i32;
type HashKey = (u64, u64);

struct NumberLink {
    width: Distance,
    height: Distance,
    size: usize,
    mate_stack: Vec<(usize, CellKey)>,
    cell_x: Vec<Distance>,
    cell_y: Vec<Distance>,
    table: Vec<CellNumber>,
    keys: Vec<CellKey>,
    mates: Vec<CellKey>,
    start: Vec<CellKey>,
    connected_x: Vec<bool>,
    connected_y: Vec<bool>,
    memo: Vec<HashMap<HashKey, f64>>,
    solved: bool,
    color: bool,
}

impl NumberLink {
    fn new(width: Distance, height: Distance, color: bool) -> Self {
        let size = (width as usize) * (height as usize);
        Self {
            width,
            height,
            size,
            mate_stack: Vec::new(),
            cell_x: vec![0; size],
            cell_y: vec![0; size],
            table: vec![0; size],
            keys: vec![0; size],
            mates: vec![0; size],
            start: vec![0; size + 1],
            connected_x: vec![false; size],
            connected_y: vec![false; size],
            memo: (0..size).map(|_| HashMap::new()).collect(),
            solved: false,
            color,
        }
    }

    fn initialize(&mut self) {
        for k in 0..self.size {
            self.mates[k] = k as CellKey;
        }

        // Generate references: (x, y) <=> CellKey in diagonal order.
        let mut x: Distance = 0;
        let mut y: Distance = 0;
        let mut cell_key: usize = 0;
        loop {
            let position = (y * self.width + x) as usize;
            self.cell_x[cell_key] = x;
            self.cell_y[cell_key] = y;
            self.keys[position] = cell_key as CellKey;
            cell_key += 1;
            if cell_key == self.size {
                break;
            }
            loop {
                x -= 1;
                y += 1;
                if x < 0 {
                    x = y;
                    y = 0;
                }
                if !(x < 0 || self.width <= x || y < 0 || self.height <= y) {
                    break;
                }
            }
        }

        // Pre-compute CellKey to look back for every cell.
        for i in 0..self.size {
            let cx = self.cell_x[i];
            let cy = self.cell_y[i];
            self.start[i] = if cy > 0 {
                self.get_cell_key(cx, cy - 1)
            } else if cx > 0 {
                self.get_cell_key(cx - 1, cy)
            } else {
                0
            };
        }
        // Guard entry.
        self.start[self.size] = self.size as CellKey;
    }

    #[inline]
    fn get_cell_key(&self, x: Distance, y: Distance) -> CellKey {
        self.keys[(y * self.width + x) as usize]
    }

    #[inline]
    fn set_cell(&mut self, x: Distance, y: Distance, value: CellNumber) {
        let k = self.get_cell_key(x, y) as usize;
        self.table[k] = value;
    }

    fn solve<W: Write>(&mut self, cell_key: usize, out: &mut W) -> io::Result<f64> {
        if cell_key == 0 {
            self.solved = false;
            // Holes (table == -1) are permanently "interior": no incident edges,
            // no coverage requirement. Mark their mate as -1 so they are never
            // required to connect. Done here (not in initialize) because the
            // table is populated after initialize().
            for k in 0..self.size {
                if self.table[k] == -1 {
                    self.mates[k] = -1;
                }
            }
        }

        // Check newly fixed cells leaving the frontier.
        if cell_key > 0 {
            let lo = self.start[cell_key - 1] as usize;
            let hi = self.start[cell_key] as usize;
            for hidden in lo..hi {
                if self.table[hidden] == -1 {
                    continue;
                }
                if self.table[hidden] == 0 {
                    // Return if the empty cell has an open endpoint.
                    if self.mates[hidden] != -1 && self.mates[hidden] != hidden as CellKey {
                        return Ok(0.0);
                    }
                } else {
                    // Return if the numbered cell has no line.
                    if self.mates[hidden] == hidden as CellKey {
                        return Ok(0.0);
                    }
                }
            }
        }

        if cell_key == self.size {
            if !self.solved {
                self.print(out)?;
                self.solved = true;
            }
            return Ok(1.0);
        }

        let start = self.start[cell_key] as usize;
        let mate_hash = Self::get_hash(&self.mates[start..cell_key]);
        if let Some(&cached) = self.memo[cell_key].get(&mate_hash) {
            return Ok(cached);
        }
        let count = self.connect(cell_key, out)?;
        self.memo[cell_key].insert(mate_hash, count);
        Ok(count)
    }

    fn connect<W: Write>(&mut self, cell_key: usize, out: &mut W) -> io::Result<f64> {
        let mut solution_count = 0.0;
        let x = self.cell_x[cell_key];
        let y = self.cell_y[cell_key];

        // Holes have no incident edges: take only the "connect nothing" branch.
        if self.table[cell_key] == -1 {
            return self.solve(cell_key + 1, out);
        }

        let mut left_cell_key: CellKey = if x > 0 { self.get_cell_key(x - 1, y) } else { -1 };
        let mut up_cell_key: CellKey = if y > 0 { self.get_cell_key(x, y - 1) } else { -1 };
        // Never link to a hole neighbour: treat it as absent.
        if left_cell_key >= 0 && self.table[left_cell_key as usize] == -1 {
            left_cell_key = -1;
        }
        if up_cell_key >= 0 && self.table[up_cell_key as usize] == -1 {
            up_cell_key = -1;
        }

        let revert_point = self.mate_stack.len();
        // Connect the cell with nothing.
        solution_count += self.solve(cell_key + 1, out)?;

        // Connect the cell with the upper cell.
        if up_cell_key >= 0 {
            if self.unite_mates(cell_key as CellKey, up_cell_key) {
                self.connected_y[cell_key] = true;
                solution_count += self.solve(cell_key + 1, out)?;
                self.connected_y[cell_key] = false;
            }
            self.revert_mates(revert_point);
        }

        // Connect the cell with the left cell (and optionally also the upper cell).
        if left_cell_key >= 0 {
            if self.unite_mates(cell_key as CellKey, left_cell_key) {
                self.connected_x[cell_key] = true;
                solution_count += self.solve(cell_key + 1, out)?;
                if up_cell_key >= 0 && self.unite_mates(cell_key as CellKey, up_cell_key) {
                    self.connected_y[cell_key] = true;
                    solution_count += self.solve(cell_key + 1, out)?;
                    self.connected_y[cell_key] = false;
                }
                self.connected_x[cell_key] = false;
            }
            self.revert_mates(revert_point);
        }

        Ok(solution_count)
    }

    fn print<W: Write>(&self, out: &mut W) -> io::Result<()> {
        for y in 0..=self.height {
            for x in 0..self.width {
                out.write_all(if self.color { b"\x1b[32m+\x1b[0m" } else { b"+" })?;
                if y % self.height == 0 {
                    out.write_all(if self.color { b"\x1b[32m---\x1b[0m" } else { b"---" })?;
                } else {
                    let k = self.get_cell_key(x, y) as usize;
                    out.write_all(if self.connected_y[k] { b" # " } else { b"   " })?;
                }
            }
            out.write_all(if self.color { b"\x1b[32m+\x1b[0m\n" } else { b"+\n" })?;
            if y >= self.height {
                break;
            }
            for x in 0..self.width {
                let k = self.get_cell_key(x, y) as usize;
                if x != 0 {
                    out.write_all(if self.connected_x[k] { b"#" } else { b" " })?;
                } else {
                    out.write_all(if self.color { b"\x1b[32m|\x1b[0m" } else { b"|" })?;
                }
                if self.table[k] != 0 {
                    write!(out, "{:03}", self.table[k])?;
                } else {
                    out.write_all(if self.connected_x[k] { b"#" } else { b" " })?;
                    out.write_all(if self.mates[k] == k as CellKey { b" " } else { b"#" })?;
                    let right_conn = x + 1 < self.width
                        && self.connected_x[self.get_cell_key(x + 1, y) as usize];
                    out.write_all(if right_conn { b"#" } else { b" " })?;
                }
            }
            out.write_all(if self.color { b"\x1b[32m|\x1b[0m\n" } else { b"|\n" })?;
        }
        Ok(())
    }

    // 128-bit XorShift hash matching the original solver's frontier key.
    #[inline]
    fn get_hash(cell_keys: &[CellKey]) -> HashKey {
        let mut x: u32 = 123_456_789;
        let mut y: u32 = 362_436_069;
        let mut z: u32 = 521_288_629;
        let mut w: u32 = 88_675_123;
        for &ck in cell_keys {
            let t = x ^ (x << 11);
            x = y;
            y = z;
            z = w;
            w = (w ^ (w >> 19)) ^ (t ^ (t >> 8)).wrapping_add((ck as i32) as u32);
        }
        ((((x as u64) << 32) | (y as u64)), (((z as u64) << 32) | (w as u64)))
    }

    #[inline]
    fn change_mates(&mut self, cell_key: usize, cell_value: CellKey) {
        let last_value = self.mates[cell_key];
        if last_value != cell_value {
            self.mate_stack.push((cell_key, last_value));
            self.mates[cell_key] = cell_value;
        }
    }

    #[inline]
    fn revert_mates(&mut self, stack_size: usize) {
        while self.mate_stack.len() > stack_size {
            if let Some((k, v)) = self.mate_stack.pop() {
                self.mates[k] = v;
            }
        }
    }

    // Connects cell_key1 and cell_key2 by a line. Returns false if constraints
    // are violated. Mates must be reverted by the caller either way.
    fn unite_mates(&mut self, cell_key1: CellKey, cell_key2: CellKey) -> bool {
        let k1 = cell_key1 as usize;
        let k2 = cell_key2 as usize;
        let end1 = self.mates[k1];
        let end2 = self.mates[k2];
        // Cannot connect any branch.
        if end1 == -1 || end2 == -1 {
            return false;
        }
        // Avoid making a cycle.
        if cell_key1 == end2 && cell_key2 == end1 {
            return false;
        }
        // Update mates to connect cell_key1 and cell_key2.
        self.change_mates(k1, -1);
        self.change_mates(k2, -1);
        self.change_mates(end1 as usize, end2);
        self.change_mates(end2 as usize, end1);
        // Check three constraints:
        //   1. cell_key1 must not be an interior node if numbered,
        //   2. cell_key2 must not be an interior node if numbered,
        //   3. Different numbers cannot be connected.
        if self.mates[k1] == -1 && self.table[k1] > 0 {
            return false;
        }
        if self.mates[k2] == -1 && self.table[k2] > 0 {
            return false;
        }
        let t1 = self.table[end1 as usize];
        let t2 = self.table[end2 as usize];
        if t1 > 0 && t2 > 0 && t1 != t2 {
            return false;
        }
        true
    }
}

fn parse_color_flag() -> bool {
    let mut color = false;
    for arg in env::args().skip(1) {
        if let Some(rest) = arg.strip_prefix("--") {
            let key = rest.split('=').next().unwrap_or(rest);
            if key == "color" {
                color = true;
            }
        }
    }
    color
}

fn format_c_sci_13(v: f64) -> String {
    let s = format!("{v:.13e}");
    if let Some((mantissa, exp_str)) = s.split_once('e') {
        let exp: i32 = exp_str.parse().unwrap_or(0);
        if exp >= 0 {
            format!("{mantissa}e+{exp:02}")
        } else {
            format!("{mantissa}e-{:02}", -exp)
        }
    } else {
        s
    }
}

fn main() {
    let color = parse_color_flag();

    let mut input = String::new();
    if let Err(err) = io::stdin().read_to_string(&mut input) {
        eprintln!("failed to read stdin: {err}");
        process::exit(1);
    }
    let mut tokens = input.split_ascii_whitespace();
    let stdout = io::stdout();
    let mut out = BufWriter::new(stdout.lock());

    loop {
        let width: Distance = match tokens.next().and_then(|t| t.parse().ok()) {
            Some(v) => v,
            None => break,
        };
        let height: Distance = match tokens.next().and_then(|t| t.parse().ok()) {
            Some(v) => v,
            None => break,
        };
        if width == 0 || height == 0 {
            break;
        }
        if width < 0 || height < 0 || (width as i64) * (height as i64) > 32_767 {
            eprintln!("invalid board size: {width}x{height}");
            let _ = out.flush();
            process::exit(1);
        }

        let mut nl = NumberLink::new(width, height, color);
        nl.initialize();
        for y in 0..nl.height {
            for x in 0..nl.width {
                let value: i32 = match tokens.next().and_then(|t| t.parse().ok()) {
                    Some(v) => v,
                    None => {
                        eprintln!("unexpected EOF reading cell ({x},{y})");
                        let _ = out.flush();
                        process::exit(1);
                    }
                };
                nl.set_cell(x, y, value as CellNumber);
            }
        }

        let solution_count = match nl.solve(0, &mut out) {
            Ok(c) => c,
            Err(err) => {
                eprintln!("write error: {err}");
                process::exit(1);
            }
        };
        let res = if solution_count < 1e13 {
            writeln!(out, "# of solutions: {solution_count:.0}")
        } else {
            writeln!(out, "# of solutions: {}", format_c_sci_13(solution_count))
        };
        if let Err(err) = res {
            eprintln!("write error: {err}");
            process::exit(1);
        }
    }

    if let Err(err) = out.flush() {
        eprintln!("flush error: {err}");
        process::exit(1);
    }
}
