import {AccountLimits} from './account-limits.js';
import {budgetState} from './usage-budget.js';
import {RequestError, errorResponse, jsonResponse} from './contract.js';

export class SyncAdmission {
  constructor(state) {
    const budgeted = budgetState(state, 'admission');
    this.usage = budgeted.usage;
    this.limits = new AccountLimits(budgeted.state.storage.sql);
  }
  async fetch(request) {
    try {
      const path = new URL(request.url).pathname;
      const {subject,id} = await request.json();
      if(path === '/sync-admit') {
        this.usage?.require(1024);
        return jsonResponse(this.limits.connect(subject));
      }
      if(path === '/sync-renew') return jsonResponse(this.limits.renew(subject,id));
      if(path === '/sync-release') {
        this.limits.release(subject,id);
        return new Response(null,{status:204});
      }
      throw new RequestError(404,'not_found','Unknown admission operation');
    } catch(error) { return errorResponse(error); }
  }
}
