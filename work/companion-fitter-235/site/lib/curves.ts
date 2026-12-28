export type Point = [number, number];

/** Left or right as a word of its own, as in "L (dB)" or "EM6L-R". A digit after it makes it part of a model name: L7, R70x. */
export const SIDE_WORD = /(^|[^a-z])(left|right|lch|rch|l|r)(?![a-z0-9])/gi;
/** Also in front of an exponent, as in 125,00E+00. */
const DECIMAL_COMMA = /^[-+]?\d+,\d+(e[-+]?\d+)?$/i;
/** 1,000.00 or 1.000,00: digits in groups of three. */
const GROUPED = { ",": /^\d{1,3}(,\d{3})+(\.\d+)?$/, ".": /^\d{1,3}(\.\d{3})+(,\d+)?$/ };
/** 1 000,25 or 1'000.25 at the start of a column. The space can be a no-break or a narrow one. */
const SPACED = /(^|[;\t"] *)(\d{1,3})[ \u00a0\u2009\u202f'’](\d{3})(?!\d)/g;
type Thousands = keyof typeof GROUPED | " ";
const GROUP_START = { ",": /\d,\d{3}/, ".": /\d\.\d{3}/, " ": /\d[ \u00a0\u2009\u202f'’]\d{3}/ };
type Columns = { hz: number; db: number };
/** What the rows of a file have in common: their sign for thousands, whether a comma is only a decimal point, how many cells they have, and the columns to read when these are not the first two. */
type Style = { thousands?: Thousands; decimalComma?: boolean; width?: number; columns?: Columns };
/** Rows of text, whatever ends them: a line feed, both characters of Windows, or the single carriage return of old Mac files. */
export const textLines = (text: string) => text.split(/\r\n?|\n/);
const isNumber = (cell: string | undefined) => !!cell && Number.isFinite(Number(cell));
const isRow = (cells: string[], { hz, db }: Columns = { hz: 0, db: 1 }) => isNumber(cells[hz]) && isNumber(cells[db]);
/** What programs write where nothing was measured. */
const NO_LEVEL = /^(?:|nan|[-+]?inf(?:inity)?|[-+]?1\.#\w+|#[a-z\d/]+[!?]?|[-–—]+|n\/?a|null|none)$/i;
/** Looks like a number, whether or not it can be read as one. A date does not. */
const NUMERIC = /^(?!\d{1,2}\.\d{1,2}\.\d{2,4}$)[-+]?[.,]?\d[\d.,'’]*(?:k\d*|e[-+]?\d+)?$/i;
/** Whole numbers with only commas between them, two and two: 20,5,71,3 is 20 Hz at 5 dB, or 20.5 Hz at 71.3 dB. No decimal comma has a space after it. */
const WHOLE_CELLS = /^[-+]?\d+(?:, *[-+]?\d+)+ *,*;?$/;
const COMMA_PAIRS = /^[-+]?\d+,\d+(?:, *[-+]?\d+,\d+)+[,;]?$/;
/** Nothing between the first two separators, as in "431.94,,-170". */
const EMPTY_LEVEL = /^(?:"[^"]*" *|[^",;\t]+), *,|^(?:"[^"]*" *|[^";\t]+)([;\t]) *\1/;

/** A row with plain minus signs, without Hz and dB, and with k as an exponent. */
function plainRow(line: string) {
  let row = line.trim();
  if (/[−–]/.test(row)) row = row.replace(/(^|[\s,;"e])[−–](?=[.,]?\d)/gi, "$1-");
  if (/[hdk]/i.test(row)) row = row.replace(/(\d)\s*(?:(k?)(?:hz|db)(?![a-z])|(k)(?![a-z\d]))/gi, (_, digit, kilo, alone) => digit + (kilo || alone ? "e3" : ""));
  return row;
}
/**
 * The cells of one row. Where quotes, a tab, a semicolon or a space already separate two numbers, a comma inside a number is
 * its decimal point, as in "20,5;71,3". Otherwise commas separate the columns, as in "100,75" or "100,75;".
 */
function rowCells(line: string, { thousands, decimalComma, width = 0, columns }: Style = {}): string[] {
  const row = thousands === " " ? plainRow(line).replace(SPACED, "$1$2$3") : plainRow(line);
  const read = (text: string) => {
    const cell = thousands && thousands !== " " && GROUPED[thousands].test(text) ? text.replaceAll(thousands, "") : text;
    return DECIMAL_COMMA.test(cell) ? cell.replace(",", ".") : cell;
  };
  // Columns found by their names are counted, so an empty cell keeps its place.
  const quoted = row.includes('"') && Array.from((columns ? row.replace(/([,;\t]) *(?=[,;\t])/g, '$1""') : row).matchAll(/"([^"]*)"|[^",;\s]+/g), cell => (cell[1] ?? cell[0]).trim());
  if (columns) return (quoted || row.split(row.includes("\t") ? "\t" : row.includes(";") ? ";" : row.includes(",") && !decimalComma ? "," : /\s+/)).map(cell => read(cell.trim()));
  let cells = (quoted || row.split(/\s*;\s*|\s+/)).map(read);
  // A quoted cell is complete as it is, and 1,000.00 without a level is not 1 and 000.00.
  const noLevel = (quoted || thousands) && isNumber(cells[0]) && NO_LEVEL.test(cells[1] ?? "?");
  if (!isRow(cells) && !decimalComma && !noLevel) cells = row.split(/[\s,;\t]+/);
  // Two separators in a row are an empty level only where the other rows have a cell more. Otherwise they align the columns.
  return EMPTY_LEVEL.test(row) && cells.filter(Boolean).length < width ? [cells[0], ""] : cells;
}
/** A row's frequency and level, or null for a heading or a note. */
export function curveRow(line: string): Point | null {
  const cells = rowCells(line);
  return isRow(cells) ? [Number(cells[0]), Number(cells[1])] : null;
}
const inOrder = (rows: Point[]) => [1, -1].some(way => rows.every(([hz], i) => !i || (hz - rows[i - 1][0]) * way >= 0));

type Reading = { rows: Point[]; /** Rows in hearing range that hold a frequency and no level. */ skipped: number; /** The first line of numbers that could not be read. */ unread?: number };
function readRows(lines: string[], style: Style) {
  const point = { ...style, decimalComma: true };
  const reading: Reading & { widths: number[]; decimals: number; commas: number; emptyLevel: boolean; grouped: boolean } = { rows: [], skipped: 0, widths: [], decimals: 0, commas: 0, emptyLevel: false, grouped: false };
  lines.forEach((line, i) => {
    const cells = rowCells(line, style), { hz, db } = style.columns ?? { hz: 0, db: 1 };
    if (isRow(cells, style.columns)) {
      reading.rows.push([Number(cells[hz]), Number(cells[db])]);
      if (EMPTY_LEVEL.test(line.trim())) reading.emptyLevel = true; else reading.widths.push(cells.filter(Boolean).length);
      if (line.includes(",")) { if (isRow(rowCells(line, point))) reading.decimals++; else reading.commas++; }
      return;
    }
    reading.grouped ||= /\d[.,\s'’]\d{3}/.test(line);
    if (!/^\s*["\d.+−–-]/.test(line)) return;
    if ((reading.rows.length || cells.length > 1) && isNumber(cells[hz]) && NO_LEVEL.test(cells[db] ?? "")) {
      if (Number(cells[hz]) >= 20 && Number(cells[hz]) <= 20000) reading.skipped++;
      return;
    }
    if (!reading.rows.length || reading.unread !== undefined) return;
    const parts = plainRow(line).split(/[\s,;"]+/).filter(Boolean);
    if (parts.length > 1 && NUMERIC.test(parts[0]) && parts.every(part => NUMERIC.test(part) || NO_LEVEL.test(part))) reading.unread = i;
  });
  return reading;
}
/** Every row of the file. Frequencies are listed in order, which tells 1,000 for one thousand from 1,000 with a decimal comma. */
function curveRows(lines: string[], known: Style = {}): Reading & { width: number; decimalComma: boolean } {
  let plain = readRows(lines, known);
  const widths = plain.widths.sort((a, b) => a - b), width = widths[widths.length >> 1] ?? 0, decimalComma = known.decimalComma ?? plain.decimals > plain.commas, style: Style = { ...known, width, decimalComma };
  if (plain.emptyLevel || decimalComma && plain.commas) plain = readRows(lines, style);
  if (!plain.grouped && inOrder(plain.rows)) return { ...plain, width, decimalComma };
  // Only a file with three digits after such a sign can read differently with it.
  const best = ([",", ".", " "] as const).filter(sign => lines.some(line => GROUP_START[sign].test(line))).map(thousands => readRows(lines, { ...style, thousands }))
    .reduce((best, reading) => inOrder(reading.rows) && (!inOrder(best.rows) || reading.rows.length > best.rows.length) ? reading : best, plain);
  // The sign for thousands still splits a frequency where every row that starts like 1 000 has more numbers than others.
  if (best.unread === undefined && !inOrder(best.rows)) {
    const split = lines.flatMap((line, i) => {
      const first = line.match(/^\s*"?(\d{1,3})[ ,\u00a0\u2009\u202f]\d{3}(?!\d)/)?.[1], cells = first ? rowCells(line, style) : [];
      return first && cells[0] === first ? [{ i, numbers: cells.filter(isNumber).length }] : [];
    });
    if (split.length && split.every(({ numbers }) => numbers > widths[0])) best.unread = split[0].i;
  }
  return { ...best, width, decimalComma };
}

const FREQUENCY = /hz|fr[eé][cq]|^f$/i;
/** The names are close to the numbers. Everything further up is a note. */
const HEADING_LINES = 40;
/** The names of the columns, when the lines above the numbers give them. */
function columnNames(lines: string[]): string[] {
  const first = lines.findIndex(line => curveRow(line)), above = lines.slice(Math.max(0, first - HEADING_LINES), Math.max(0, first)).map(text => {
    // A unit stays with its name, so spaces can separate the columns, as in "Frequency (Hz) Left (dB)".
    const line = text.replace(/^[*#;%"\s]+/, "").replace(/(\S) +(?=[([])/g, "$1").trim();
    return line.split([/\t/, /;/, /,/, /\s{2,}/].find(separator => separator.test(line)) ?? /\s/);
  });
  const named = (frequency: number) => {
    const columns: string[] = [];
    // Names and units can each have a line of their own.
    for (const names of above) if (FREQUENCY.test(names[frequency] ?? "")) names.forEach((name, column) => { columns[column] = `${columns[column] ?? ""} ${name}`.trim(); });
    return columns;
  };
  // Without a frequency in front it is a note, as in "Average of L, R", unless the numbers below prove otherwise.
  return above.some(names => FREQUENCY.test(names[0])) ? named(0) : named(above.findLast(names => names.some(name => FREQUENCY.test(name)))?.findIndex(name => FREQUENCY.test(name)) ?? 0);
}
const LEVEL = /db|spl|level|magnitude|amplitude|pegel|niveau|gain|raw/i;
const OTHER_UNIT = "deg(?:rees?)?|grad|°|rad|ohms?|[Ω\u2126]|m?v(?:rms)?|volts?|percent|%|ms";
const IN_BRACKETS = new RegExp(`[([]\\s*(?:${OTHER_UNIT})\\s*[)\\]]`, "i");
/** A unit without brackets counts only after the name of a quantity, because "DT 990 250 Ohm" is a headphone. */
const OTHER_NAME = new RegExp(`^(?:(?:(?:min(?:imum)?|excess|(?:un)?wrapped) )?(?:phasen?(?: angle)?|impedan[cz]e?|impedanz|voltage|coherence|group delay)(?:[\\s_/-]*(?:in )?(?:${OTHER_UNIT}))?|(?:(?:level|magnitude|amplitude|thd|distortion)[\\s_/-]+)?(?:${OTHER_UNIT}))$`, "i");
/** Phase, impedance, voltage and the like, by name or by unit. Anything in dB is a level. */
const otherQuantity = (name: string) => !/db|spl/i.test(name) && (IN_BRACKETS.test(name) || OTHER_NAME.test(name.replace(/[([].*$/, "").replaceAll('"', "").trim()));
/** The columns to read by their names. The first two are kept unless their names speak against it. */
function namedColumns(names: string[], width: number): Columns | "other" | undefined {
  const hz = names.findIndex(name => FREQUENCY.test(name)), count = names.findLastIndex(Boolean) + 1, other = !hz && otherQuantity(names[1] ?? "");
  // A note above the numbers has as many parts as the rows only by chance. A heading for the first two columns alone still names them.
  if (hz < 0 || count !== width && !(other && count === 2) || !hz && !other) return;
  const db = names.findIndex((name, column) => column !== hz && LEVEL.test(name) && !otherQuantity(name));
  return db >= 0 ? { hz, db } : hz ? undefined : "other";
}

/** The rows of a file and what its heading says about them. */
function readCurve(input: string): Reading & { names: string[]; columns: Columns; /** The first two columns are something else than frequency and level. */ other: boolean } {
  const lines = textLines(input), plain = curveRows(lines), names = columnNames(lines), columns = namedColumns(names, plain.width);
  // Most frequencies of a curve are above 200 Hz, and no level is above 200 dB.
  const frequencies = (rows: Point[], column: 0 | 1) => rows.filter(row => row[column] > 200).length > rows.length / 2;
  if (columns && columns !== "other") {
    const named = curveRows(lines, { columns, decimalComma: plain.decimalComma });
    // A note above good columns can look like a heading.
    if (named.rows.length && (!columns.hz || frequencies(named.rows, 0) && (inOrder(named.rows) || !inOrder(plain.rows) && !frequencies(plain.rows, 0)))) return { ...named, names, columns, other: false };
  }
  return { ...plain, names: FREQUENCY.test(names[0] ?? "") ? names : [], columns: { hz: 0, db: 1 }, other: columns === "other" || frequencies(plain.rows, 1) };
}

/** Commas that could separate columns or mark decimals. A heading with a name for every column settles it, and so does a decimal point or a space after every comma. */
function unclearCommas(lines: string[]) {
  // A point in front of three digits and a comma is a sign for thousands, as in 1.036,2.
  const numbers = lines.map((line, i) => ({ i, row: plainRow(line).replace(/^([-+]?\d{1,3})\.(?=\d{3},)/, "$1") })).filter(({ row }) => /^[-+]?\d[-+\d.,; ]*$/.test(row) && row.includes(","));
  const whole = numbers.filter(({ row }) => WHOLE_CELLS.test(row));
  if (whole.length <= numbers.length / 2 || numbers.some(({ row }) => /\d\.\d/.test(row)) || !whole.some(({ row }) => /,[-+]?\d/.test(row))) return false;
  // Columns give every row the same number of cells. Decimals are left out where a number is round.
  const cells = whole.map(({ row }) => row.replace(/;$/, "").split(",").length), widest = Math.max(...whole.map(({ row }) => row.match(/\d+/g)!.length));
  if (widest < 3 || cells.every(count => count === cells[0]) && whole.filter(({ row }) => COMMA_PAIRS.test(row)).length <= whole.length / 2) return false;
  // The last line above the numbers counts. A line with units under it can leave out a name.
  const headings = lines.slice(0, numbers[0].i).map(line => line.replace(/"[^"]*"/g, "name").replace(/[,;\s]+$/, "").split(/[,;\t]/).length).filter(count => count > 1);
  return !headings.includes(widest) || headings[headings.length - 1] < 3;
}

/** What to say beside a file: which side is used when it has a column for each, and how many rows have no level. */
export function curveSideNote(input: string): string | undefined {
  const { names, columns, skipped } = readCurve(input), sides = names.map(name => {
    const words = new Set(Array.from(name.matchAll(SIDE_WORD), ([, , word]) => /^l/i.test(word) ? "left" : "right"));
    return words.size === 1 ? [...words][0] : "";
  });
  const used = sides[columns.db], notes: string[] = [];
  if (used && sides.some((side, column) => column !== columns.hz && side && side !== used)) notes.push(`This file has left and right columns, and only the ${used} one is used.`);
  if (skipped) notes.push(skipped === 1 ? "1 row has no level and is skipped." : `${skipped} rows have no level and are skipped.`);
  return notes.join(" ") || undefined;
}

/** `opened` is for a file somebody just chose: it is refused when part of it can’t be read or its columns are something else. Stored files and catalogs are read as far as they go. */
export function parseCurve(input: string, normalize = true, opened = false): Point[] {
  if (input.length > 4_000_000) throw new Error("File is too large (4 MB maximum).");
  const { rows, names, columns, other, unread } = readCurve(input), level = names[columns.db] ?? "";
  // A number in front makes it the reference of a level, as in "SPL re 20 µPa".
  if (/(^|[^a-z])[mu]?pa(scals?)?(?![a-z0-9])/i.test(level) && !/db|\d\s*(micro\s*|[muµμ])?pa/i.test(level)) throw new Error("This file is in pascal. Export it in dB.");
  if (opened && unclearCommas(textLines(input))) throw new Error("The commas in this file could separate columns or mark decimals. Export it with decimal points, or with semicolons between the columns.");
  if (opened && other) throw new Error("The first two columns of this file aren’t frequency and level. Export it with frequency in Hz and level in dB.");
  if (rows.length >= 10 && rows.filter(([hz]) => hz >= 0.02 && hz <= 20).length > rows.length / 2) throw new Error("This file seems to use kHz. Export it in Hz.");
  if (opened && unread !== undefined) throw new Error(`Line ${unread + 1} can’t be read: “${textLines(input)[unread].trim().slice(0, 40)}”. Every row should look like this: 1000 72.5`);
  const points = rows.filter(([hz, db]) => hz >= 20 && hz <= 20000 && db >= -200 && db <= 200);
  points.sort((a, b) => a[0] - b[0]);
  const unique = points.filter((point, index) => index === 0 || point[0] !== points[index - 1][0]);
  if (unique.length < 10) throw new Error("Add at least 10 frequency/gain rows between 20 Hz and 20 kHz. A row looks like this: 1000 72.5");
  let reduced = unique;
  if (unique.length > 2000) {
    let cursor = 0;
    const low = unique[0][0], high = unique[unique.length - 1][0];
    reduced = Array.from({ length: 2000 }, (_, i) => {
      const hz = low * (high / low) ** (i / 1999);
      while (cursor < unique.length - 2 && unique[cursor + 1][0] < hz) cursor++;
      const [x0, y0] = unique[cursor], [x1, y1] = unique[cursor + 1];
      return [hz, y0 + (y1 - y0) * Math.log(hz / x0) / Math.log(x1 / x0)] as Point;
    });
  }
  const at = (hz: number) => { if(hz<=unique[0][0]) return unique[0][1]; for (let i=1;i<unique.length;i++) if (unique[i][0] >= hz) { const [x0,y0]=unique[i-1], [x1,y1]=unique[i]; return y0+(y1-y0)*Math.log(hz/x0)/Math.log(x1/x0); } return unique[unique.length-1][1]; };
  const reference = at(1000);
  return reduced.map(([hz,gain]) => [hz, +(gain-(normalize ? reference : 0)).toFixed(4)]);
}
