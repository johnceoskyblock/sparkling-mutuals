/** Compare against durable state, including after eviction and while an alarm is firing. */
export async function scheduleAlarm(storage:Pick<DurableObjectStorage,'getAlarm'|'setAlarm'|'deleteAlarm'>,next:number){
 const existing=await storage.getAlarm();
 if(Number.isFinite(next)){if(existing!==next)await storage.setAlarm(next);}
 else if(existing!==null)await storage.deleteAlarm();
}
