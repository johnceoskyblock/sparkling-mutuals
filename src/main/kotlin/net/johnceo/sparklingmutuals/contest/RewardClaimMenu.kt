package net.johnceo.sparklingmutuals.contest

/** Do not infer claims from a partially loaded or unrecognized contest menu. */
internal class RewardClaimMenu {
 companion object {
  fun isRewardHead(lore:List<String>):Boolean {
   val lines=lore.map { it.replace(Regex("§[0-9a-fk-or]",RegexOption.IGNORE_CASE),"").trim().replace('’','\'') }
   return "Miria's Contest" in lines && "Click to claim reward!" in lines
  }
 }
 private var menu:Int?=null
 private var anchored=false
 private var bulkBaseline:Int?=null
 private var bulkUntil=Long.MIN_VALUE
 private var singleBaseline:Int?=null
 private var singleUntil=Long.MIN_VALUE
 private var awaitingUntil=Long.MIN_VALUE
 private var candidate:Int?=null
 private var since=0L
 fun reset(){leaveMenu();singleBaseline=null;singleUntil=Long.MIN_VALUE;bulkBaseline=null;bulkUntil=Long.MIN_VALUE}
 fun leaveMenu(){menu=null;anchored=false;awaitingUntil=Long.MIN_VALUE;candidate=null;since=0}
 fun anchor(menuId:Int,heads:Int,known:Int?,valid:Boolean,now:Long,single:Boolean=false) {
  if(menu!=menuId){leaveMenu();menu=menuId}
  if(valid && known!=null && known>0 && heads==known){
   anchored=true;awaitingUntil=now+15000;candidate=null
   singleBaseline=known.takeIf { single };singleUntil=if(single)now+15000 else Long.MIN_VALUE
   bulkBaseline=known.takeIf { !single };bulkUntil=if(!single)now+15000 else Long.MIN_VALUE
  }
 }
 fun observe(menuId:Int,heads:Int,known:Int?,valid:Boolean,now:Long):Int? {
  if(menu!=menuId){leaveMenu();menu=menuId}
  if(!valid || known==null || heads !in 0..28 || known !in 0..28){candidate=null;return null}
  if(!anchored && heads!=known){candidate=null;return null}
  if(anchored && (heads>=known || now>awaitingUntil)){candidate=null;return null}
  if(candidate!=heads){candidate=heads;since=now;return null}
  if(now-since<1000)return null
  candidate=null
  if(!anchored){anchored=true;return null}
  awaitingUntil=Long.MIN_VALUE;singleBaseline=null;singleUntil=Long.MIN_VALUE;bulkBaseline=null;bulkUntil=Long.MIN_VALUE
  return heads
 }
 fun confirmSingle(now:Long,known:Int?):Int? {
  val baseline=singleBaseline
  singleBaseline=null
  if(baseline==null || known!=baseline || now>singleUntil){singleUntil=Long.MIN_VALUE;return null}
  singleUntil=Long.MIN_VALUE;awaitingUntil=Long.MIN_VALUE;candidate=null
  return baseline-1
 }
 fun confirmBulk(now:Long,known:Int?):Int? {
  val baseline=bulkBaseline
  bulkBaseline=null
  if(baseline==null || known!=baseline || now>bulkUntil){bulkUntil=Long.MIN_VALUE;return null}
  bulkUntil=Long.MIN_VALUE;awaitingUntil=Long.MIN_VALUE;candidate=null
  return 0
 }
}
