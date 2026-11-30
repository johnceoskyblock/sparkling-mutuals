// SM Party Finder reference aa4a107; see FINDER_LICENSE_NOTICE.md and repository LICENSE.
const MAX_SEQUENCE = 9007199254740991;
function check(value, condition) {
  if (!condition) throw new Error("Invalid protocol");
}
function object(v) {
  check(v, !!v && typeof v === "object" && !Array.isArray(v));
  return v;
}
function integer(v, min = 0, max = MAX_SEQUENCE) {
  check(v, typeof v === "number" && Number.isSafeInteger(v) && v >= min && v <= max);
  return v;
}
function text(v, max = 128) {
  check(v, typeof v === "string" && v.length > 0 && v.length <= max);
  return v;
}
function uuid(v) {
  const s = text(v, 32);
  check(v, /^[0-9a-f]{32}$/.test(s));
  return s;
}
export {
  MAX_SEQUENCE,
  check,
  integer,
  object,
  text,
  uuid
};
