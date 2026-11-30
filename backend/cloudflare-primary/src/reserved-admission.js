// Persist allowances BEFORE consuming them. Restart/eviction loses unused slots
// conservatively; it never grants the same quota twice. Only four phase entries.
export class ReservedAdmission {
  constructor(storage) {
    this.storage = storage;
    this.reservations = new Map();
    this.pending = Promise.resolve();
  }
  take(phase, budget, now) {
    const operation = this.pending.then(() => this.consume(phase, budget, now));
    this.pending = operation.catch(() => {});
    return operation;
  }
  async consume(phase, budget, now) {
    const previous = this.reservations.get(phase) ?? {};
    const windows = [
      {name:'minute', key:phase, duration:60000, limit:budget.minute},
      ...(Number.isFinite(budget.day) ? [{name:'day', key:phase+'-day', duration:86400000, limit:budget.day}] : [])
    ];
    const dayEnd = (Math.floor(now / 86400000) + 1) * 86400000;
    if (previous.day) previous.day.until = Math.min(previous.day.until, dayEnd);
    const valid = value => value && value.left > 0 && now < value.until;
    if (windows.every(w => valid(previous[w.name]))) {
      for (const w of windows) previous[w.name].left--;
      return {retry:0};
    }
    const result = await this.storage.transaction(async storage => {
      const next = {...previous}, writes = [];
      let retry=0, reason='minute-budget';
      for (const w of windows) {
        if (valid(next[w.name])) continue;
        let value = await storage.get(w.key);
        if (!value || now >= value.until) value = {until:w.name === 'day' ? dayEnd : now+w.duration,count:0};
        // Preserve already charged allowances when migrating a rolling window.
        if (w.name === 'day' && value.until > dayEnd) {
          value = {...value, until:dayEnd};
          await storage.put(w.key, value);
        }
        const remaining = w.limit-value.count;
        if (remaining <= 0) {
          const wait=Math.max(1,Math.ceil((value.until-now)/1000));
          if (wait>=retry) { retry=wait; reason=w.name+'-budget'; }
          continue;
        }
        const count=Math.min(16,remaining);
        next[w.name]={until:value.until,left:count};
        writes.push([w.key,{until:value.until,count:value.count+count}]);
      }
      if (retry) return {retry,reason};
      for (const [key,value] of writes) await storage.put(key,value);
      return {retry:0,next};
    });
    if (result.retry) return result;
    for (const w of windows) result.next[w.name].left--;
    this.reservations.set(phase,result.next);
    return {retry:0};
  }
}
