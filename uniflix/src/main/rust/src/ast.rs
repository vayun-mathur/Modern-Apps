//! Statement, declaration, and pattern AST nodes for the `UniFlix` JavaScript engine.

pub use crate::ast_expr::{
    ArrayElem, ArrowBody, AssignOp, AssignTarget, BinaryOp, CallArg, Expr, LogicalOp, MemberProp,
    ObjectProp, UnaryOp, UpdateOp,
};

/// A parsed JavaScript program (top-level statement list).
#[derive(Debug, Clone)]
pub struct Program {
    /// Top-level statements in source order.
    pub stmts: Vec<Stmt>,
}

/// Variable declaration kind (`var`, `let`, or `const`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum VarKind {
    /// Function-scoped, hoisted `var`.
    Var,
    /// Block-scoped `let`.
    Let,
    /// Block-scoped immutable `const`.
    Const,
}

/// Single variable declarator (`pattern [= init]`).
#[derive(Debug, Clone)]
pub struct VarDeclarator {
    /// Binding pattern (identifier, array destructuring, or object destructuring).
    pub pattern: Pattern,
    /// Optional initializer expression.
    pub init: Option<Expr>,
}

/// Function parameter definition.
#[derive(Debug, Clone)]
pub struct Param {
    /// Parameter binding pattern.
    pub pattern: Pattern,
    /// Optional default value expression.
    pub default: Option<Expr>,
    /// True when prefixed with `...`.
    pub rest: bool,
}

/// Destructuring and identifier binding pattern.
#[derive(Debug, Clone)]
pub enum Pattern {
    /// Simple identifier binding.
    Ident(String),
    /// Array destructuring `[a, , b = 1, ...rest]`.
    Array {
        /// Positional elements (`None` for elided holes).
        elems: Vec<Option<PatternElem>>,
        /// Optional trailing rest pattern (`...rest`).
        rest: Option<Box<Pattern>>,
    },
    /// Object destructuring `{ a, b: c = 2, ...rest }`.
    Object {
        /// Property bindings.
        props: Vec<ObjPatProp>,
        /// Optional trailing rest identifier (`...rest`).
        rest: Option<String>,
    },
}

/// Element inside an array destructuring pattern.
#[derive(Debug, Clone)]
pub struct PatternElem {
    /// Target pattern.
    pub pattern: Pattern,
    /// Optional default expression.
    pub default: Option<Expr>,
}

/// Property binding inside an object destructuring pattern.
#[derive(Debug, Clone)]
pub struct ObjPatProp {
    /// Property key name or computed key expression.
    pub key: PropKey,
    /// Target pattern to bind the property value to.
    pub pattern: Pattern,
    /// Optional default value when property is `undefined`.
    pub default: Option<Expr>,
}

/// Property key in object literals and object patterns.
#[derive(Debug, Clone)]
pub enum PropKey {
    /// Static identifier, keyword, string, or number key.
    Static(String),
    /// Computed `[expr]` key.
    Computed(Box<Expr>),
}

/// Statement AST node.
#[derive(Debug, Clone)]
pub enum Stmt {
    /// `{ stmts... }`
    Block(Vec<Stmt>),
    /// `var`/`let`/`const` declaration list.
    VarDecl {
        /// Declaration kind.
        kind: VarKind,
        /// Declared bindings.
        decls: Vec<VarDeclarator>,
    },
    /// `function name(params) { body }` (or `async function`).
    FunctionDecl {
        /// Function name.
        name: String,
        /// Formal parameters.
        params: Vec<Param>,
        /// Function body statements.
        body: Vec<Stmt>,
        /// True for `async function`.
        is_async: bool,
    },
    /// `return [expr];`
    Return(Option<Expr>),
    /// `throw expr;`
    Throw(Expr),
    /// `if (cond) then_branch [else else_branch]`
    If {
        /// Condition expression.
        cond: Expr,
        /// Then branch statement.
        then_branch: Box<Stmt>,
        /// Optional else branch statement.
        else_branch: Option<Box<Stmt>>,
    },
    /// `while (cond) body`
    While {
        /// Loop condition.
        cond: Expr,
        /// Loop body.
        body: Box<Stmt>,
    },
    /// `do body while (cond);`
    DoWhile {
        /// Loop body.
        body: Box<Stmt>,
        /// Loop condition.
        cond: Expr,
    },
    /// `for (init; cond; update) body`
    For {
        /// Optional initializer (`var`/`let`/`const` or expression).
        init: Option<Box<ForInit>>,
        /// Optional condition expression.
        cond: Option<Expr>,
        /// Optional update expression.
        update: Option<Expr>,
        /// Loop body.
        body: Box<Stmt>,
    },
    /// `for (left in right) body`
    ForIn {
        /// Loop binding target.
        left: ForEachLeft,
        /// Object expression to enumerate keys of.
        right: Expr,
        /// Loop body.
        body: Box<Stmt>,
    },
    /// `for (left of right) body`
    ForOf {
        /// Loop binding target.
        left: ForEachLeft,
        /// Iterable expression.
        right: Expr,
        /// Loop body.
        body: Box<Stmt>,
    },
    /// `switch (discriminant) { cases... }`
    Switch {
        /// Value matched against each `case`.
        discriminant: Expr,
        /// Ordered `case` and `default` clauses.
        cases: Vec<SwitchCase>,
    },
    /// `break [label];`
    Break(Option<String>),
    /// `continue [label];`
    Continue(Option<String>),
    /// `try { body } [catch (param) { handler }] [finally { finalizer }]`
    Try {
        /// Guarded block.
        body: Vec<Stmt>,
        /// Optional catch clause: `(optional binding pattern, handler statements)`.
        catch: Option<(Option<Pattern>, Vec<Stmt>)>,
        /// Optional finally block.
        finally: Option<Vec<Stmt>>,
    },
    /// `label: stmt`
    Labeled {
        /// Label name.
        label: String,
        /// Inner statement.
        stmt: Box<Stmt>,
    },
    /// Expression statement.
    Expr(Expr),
    /// Empty statement `;`.
    Empty,
}

/// Initializer slot of a C-style `for` loop.
#[derive(Debug, Clone)]
pub enum ForInit {
    /// Variable declaration (`var`/`let`/`const`).
    VarDecl {
        /// Declaration kind.
        kind: VarKind,
        /// Declarators.
        decls: Vec<VarDeclarator>,
    },
    /// Plain expression.
    Expr(Expr),
}

/// Left-hand target of `for..in` or `for..of`.
#[derive(Debug, Clone)]
pub enum ForEachLeft {
    /// Newly declared binding (`var`/`let`/`const pattern`).
    VarDecl {
        /// Declaration kind.
        kind: VarKind,
        /// Binding pattern.
        pattern: Pattern,
    },
    /// Existing assignment target expression.
    Target(Expr),
}

/// Single `case` or `default` clause inside a `switch` statement.
#[derive(Debug, Clone)]
pub struct SwitchCase {
    /// `Some(expr)` for `case expr:`, `None` for `default:`.
    pub test: Option<Expr>,
    /// Statements belonging to this clause.
    pub body: Vec<Stmt>,
}
