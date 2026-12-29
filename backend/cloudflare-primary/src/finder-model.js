// SM Party Finder reference aa4a107; see FINDER_LICENSE_NOTICE.md and repository LICENSE.
class FinderError extends Error {
  constructor(code) {
    super(code);
    this.code = code;
  }
  code;
}
function need(ok, code = "invalid_request") {
  if (!ok) throw new FinderError(code);
}
const name = (v) => {
  need(typeof v === "string" && /^[A-Za-z0-9_]{1,16}$/.test(v));
  return v;
};
const id = (v) => {
  need(typeof v === "string" && /^[0-9a-f]{32}$/.test(v));
  return v;
};
const obj = (v) => {
  need(!!v && typeof v === "object" && !Array.isArray(v));
  return v;
};
const modes = ["unique", "full_clear", "sparkling", "warp_doom", "warp_wumpa"];
const gearRequirements = ["masterful_capture_balls", "eagle_pet", "majestic_belt"];
function parseDraft(v) {
  const b = obj(v);
  need(modes.includes(b.mode) && typeof b.hotspot === "boolean");
  need(Array.isArray(b.members) && b.members.length >= 1 && b.members.length <= 4);
  const members = b.members.map(id);
  need(new Set(members).size === members.length);
  need(b.minimumSafariLevel === undefined || Number.isInteger(b.minimumSafariLevel)
    && b.minimumSafariLevel >= 1 && b.minimumSafariLevel <= 2147483647);
  const gear = b.requiredGear === undefined ? [] : b.requiredGear;
  need(Array.isArray(gear) && gear.length <= gearRequirements.length
    && gear.every(value => gearRequirements.includes(value)) && new Set(gear).size === gear.length);
  return { mode: b.mode, hotspot: b.hotspot, members,
    ...(b.minimumSafariLevel === undefined ? {} : { minimumSafariLevel: b.minimumSafariLevel }),
    requiredGear: gearRequirements.filter(value => gear.includes(value)) };
}
class FinderStore {
  listings = [];
  joins = [];
  constructor(raw) {
    if (raw) {
      this.listings = raw.listings ?? [];
      this.joins = raw.joins ?? [];
    }
  }
  snapshot() {
    return { listings: this.listings, joins: this.joins };
  }
  prune(now) {
    this.listings = this.listings.filter((x) => now - x.updated < 12e4);
    const hosts = new Set(this.listings.map((x) => x.id));
    this.joins = this.joins.filter((x) => x.expires > now && hosts.has(x.host));
  }
  list(now) {
    this.prune(now);
    return this.listings;
  }
  publish(self, username, d, now) {
    id(self);
    name(username);
    d = parseDraft(d);
    this.prune(now);
    need(d.members.includes(self));
    const old = this.listings.find((x) => x.id === self);
    need(old || this.listings.length < 200, "capacity");
    const changed = old && (old.mode !== d.mode || old.hotspot !== d.hotspot
      || old.minimumSafariLevel !== d.minimumSafariLevel
      || JSON.stringify(old.requiredGear ?? []) !== JSON.stringify(d.requiredGear));
    const revision = !old || changed ? crypto.randomUUID() : old.revision;
    if (changed) this.joins = this.joins.filter((x) => x.host !== self);
    this.joins = this.joins.filter((x) => x.host !== self || !d.members.includes(x.guest));
    const keep = this.joins.filter((x) => x.host === self).sort((a, b) => a.created - b.created).slice(0, 4 - d.members.length).map((x) => x.id);
    this.joins = this.joins.filter((x) => x.host !== self || keep.includes(x.id));
    const row = { ...d, id: self, name: username, updated: now, revision };
    this.listings = this.listings.filter((x) => x.id !== self);
    this.listings.push(row);
    return row;
  }
  remove(self) {
    this.listings = this.listings.filter((x) => x.id !== self);
    this.joins = this.joins.filter((x) => x.host !== self);
  }
  join(self, username, host, now) {
    id(self);
    name(username);
    this.prune(now);
    const party = this.listings.find((x) => x.id === host);
    need(party, "party_expired");
    need(host !== self && !party.members.includes(self), "already_member");
    const old = this.joins.find((x) => x.guest === self && x.host === host);
    if (old) return old;
    need(!this.joins.some((x) => x.guest === self), "request_pending");
    need(this.joins.length < 800, "capacity");
    const pending = this.joins.filter((x) => x.host === host);
    need(party.members.length + pending.length < 4, "party_full");
    const joined = { id: crypto.randomUUID(), host, guest: self, name: username, created: now, expires: now + 6e4, status: "pending", revision: party.revision, mode: party.mode, hotspot: party.hotspot, hostName: party.name };
    this.joins.push(joined);
    return joined;
  }
  requests(self, now) {
    this.prune(now);
    return this.joins.filter((x) => x.host === self || x.guest === self);
  }
  invited(self, request, now) {
    this.prune(now);
    const r = this.joins.find((x) => x.id === request);
    need(r && r.host === self, "request_expired");
    r.status = "invited";
    return r;
  }
  cancel(self, request) {
    this.joins = this.joins.filter((x) => x.id !== request || x.guest !== self && x.host !== self);
  }
}
export {
  FinderError,
  FinderStore,
  id,
  modes,
  name,
  need,
  obj,
  parseDraft
};
