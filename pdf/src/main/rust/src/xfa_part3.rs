// XFA `<template>` AST and parser (`pageSet`/`pageArea`/`contentArea`, `subform`, `field`,
// `draw`, `exclGroup`, `ui`, `caption`, `items`, `bind`, `occur`, `font`, `para`, `border`, `margin`).

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum XfaLayout {
    Position,
    Tb,
    LrTb,
    RlTb,
    Row,
    RlRow,
    Table,
}

impl XfaLayout {
    fn from_attr(s: Option<&str>) -> Self {
        match s.unwrap_or("position").trim() {
            "tb" => Self::Tb,
            "lr-tb" => Self::LrTb,
            "rl-tb" => Self::RlTb,
            "row" => Self::Row,
            "rl-row" => Self::RlRow,
            "table" => Self::Table,
            _ => Self::Position,
        }
    }
}

#[derive(Clone, Copy, Debug, Default)]
struct XfaMargin {
    top: f32,
    right: f32,
    bottom: f32,
    left: f32,
}

#[derive(Clone, Debug)]
struct XfaFont {
    size: f32,
    bold: bool,
    italic: bool,
    family: u8, // 0 sans, 1 serif, 2 mono
    argb: u32,
}

impl Default for XfaFont {
    fn default() -> Self {
        Self { size: 10.0, bold: false, italic: false, family: 0, argb: 0xFF00_0000 }
    }
}

#[derive(Clone, Copy, Debug, Default)]
struct XfaPara {
    h_align: u8, // 0 left, 1 center, 2 right
    v_align: u8, // 0 top, 1 middle, 2 bottom
}

#[derive(Clone, Debug, Default)]
struct XfaBorder {
    stroke_argb: Option<u32>,
    fill_argb: Option<u32>,
    thickness: f32,
    bottom_only: bool,
    radius: f32,
}

#[derive(Clone, Debug)]
enum XfaBindMatch {
    Once,
    DataRef(String),
    Global,
    None,
}

#[derive(Clone, Debug)]
struct XfaBind {
    kind: XfaBindMatch,
}

impl Default for XfaBind {
    fn default() -> Self {
        Self { kind: XfaBindMatch::Once }
    }
}

#[derive(Clone, Copy, Debug)]
struct XfaOccur {
    min: usize,
    max: Option<usize>, // None = unbounded (-1)
    initial: usize,
}

impl Default for XfaOccur {
    fn default() -> Self {
        Self { min: 1, max: Some(1), initial: 1 }
    }
}

#[derive(Clone, Debug)]
struct XfaCaption {
    text: String,
    placement: String, // "left" | "right" | "top" | "bottom" | "inline"
    reserve: Option<f32>,
    font: XfaFont,
    para: XfaPara,
}

#[derive(Clone, Debug)]
enum XfaUiKind {
    TextEdit,
    NumericEdit,
    DateTimeEdit,
    ChoiceList { multi_select: bool, open: String },
    CheckButton { round: bool },
    Button,
    Signature,
    ImageEdit,
}

#[derive(Clone, Debug)]
enum XfaDrawContent {
    Text(String),
    Line { slope_down: bool, stroke_argb: u32, thickness: f32 },
    Rectangle { stroke_argb: Option<u32>, fill_argb: Option<u32>, thickness: f32, radius: f32 },
    Arc { stroke_argb: Option<u32>, fill_argb: Option<u32>, thickness: f32, start_deg: f32, sweep_deg: f32 },
    Empty,
}

#[derive(Clone, Debug)]
struct XfaContentArea {
    #[allow(dead_code)]
    name: String,
    x: f32,
    y: f32,
    w: f32,
    h: f32,
}

#[derive(Clone, Debug)]
struct XfaPageArea {
    #[allow(dead_code)]
    name: String,
    width: f32,
    height: f32,
    content_areas: Vec<XfaContentArea>,
    static_nodes: Vec<XfaNode>,
}

#[derive(Clone, Debug)]
struct XfaPageSet {
    areas: Vec<XfaPageArea>,
}

#[derive(Clone, Debug)]
struct XfaField {
    name: String,
    x: f32,
    y: f32,
    w: Option<f32>,
    h: Option<f32>,
    margin: XfaMargin,
    border: XfaBorder,
    font: XfaFont,
    para: XfaPara,
    ui: XfaUiKind,
    caption: Option<XfaCaption>,
    value: String,
    items_display: Vec<String>,
    items_save: Vec<String>,
    bind: XfaBind,
    occur: XfaOccur,
    calculate: Option<String>,
    read_only: bool,
    multiline: bool,
    max_chars: u32,
    password: bool,
    hidden: bool,
    data_path: String,
}

#[derive(Clone, Debug)]
struct XfaDraw {
    #[allow(dead_code)]
    name: String,
    x: f32,
    y: f32,
    w: Option<f32>,
    h: Option<f32>,
    margin: XfaMargin,
    border: XfaBorder,
    font: XfaFont,
    para: XfaPara,
    content: XfaDrawContent,
    hidden: bool,
}

#[derive(Clone, Debug)]
struct XfaExclGroup {
    name: String,
    x: f32,
    y: f32,
    w: Option<f32>,
    h: Option<f32>,
    layout: XfaLayout,
    margin: XfaMargin,
    border: XfaBorder,
    bind: XfaBind,
    value: String,
    caption: Option<XfaCaption>,
    fields: Vec<XfaField>,
    hidden: bool,
    data_path: String,
}

#[derive(Clone, Debug)]
struct XfaSubform {
    name: String,
    layout: XfaLayout,
    column_widths: Vec<f32>,
    x: f32,
    y: f32,
    w: Option<f32>,
    h: Option<f32>,
    margin: XfaMargin,
    border: XfaBorder,
    bind: XfaBind,
    occur: XfaOccur,
    page_set: Option<XfaPageSet>,
    children: Vec<XfaNode>,
    hidden: bool,
    data_path: String,
}

#[derive(Clone, Debug)]
enum XfaNode {
    Subform(XfaSubform),
    Field(XfaField),
    Draw(XfaDraw),
    ExclGroup(XfaExclGroup),
}

#[derive(Clone, Debug)]
struct XfaTemplate {
    root_subforms: Vec<XfaSubform>,
}

