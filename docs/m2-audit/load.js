import http from 'k6/http';
import exec from 'k6/execution';
import {Trend, Rate} from 'k6/metrics';

const names = ['create','detail','sent','received','cancel','list','unread','read'];
const latency = names.map(n => new Trend(n+'_ms',true));
const errors = names.map(n => new Rate(n+'_errors'));
export const options = {vus:Number(__ENV.VUS), ...(__ENV.FIXED === 'yes' ? {iterations:({2:146,4:1033,12:3071})[__ENV.VUS]} : {duration:__ENV.DURATION}),
    summaryTrendStats:['med','p(95)','p(99)','max','count']};
const gifts='http://127.0.0.1:18080/api/sealeds', notices='http://127.0.0.1:18080/api/notifications';
export default function () {
    const i=exec.scenario.iterationInTest;
    function call(n,method,url,code,recipient=false,payload=null) {
        const headers={Authorization:recipient?__ENV.RECIPIENT:__ENV.SENDER};
        if (payload) {
            headers['Content-Type']='application/json';
            headers['Idempotency-Key']=__ENV.RUN+'-'+i;
        }
        const r=http.request(method,url,payload,{headers,tags:{name:names[n]}});
        latency[n].add(r.timings.duration);
        errors[n].add(r.status!==code);
        return r;
    }
    const r=call(0,'POST',gifts,201,false,JSON.stringify({recipientId:8,title:'audit-title',content:'audit-body',revealAt:'2099-01-01T00:00:00Z'}));
    const id=r.status===201?r.json('id'):null;
    if(id) call(1,'GET',gifts+'/'+id,200,true);
    call(2,'GET',gifts+'/sent',200);
    call(3,'GET',gifts+'/received',200,true);
    if(id) call(4,'POST',gifts+'/'+id+'/cancel',204);
    call(5,'GET',notices,200,true);
    call(6,'GET',notices+'/unread-count',200,true);
    call(7,'PATCH',notices+'/'+(Number(__ENV.FIRST)+i)+'/read',204,true);
}
export function handleSummary(data) {
    const seconds=data.state.testRunDurationMs/1000;
    const metrics={seconds, vus:Number(__ENV.VUS), duration:__ENV.FIXED === 'yes' ? 'fixed iterations':__ENV.DURATION};
    names.forEach(n=>{
        const t=data.metrics[n+'_ms'].values;
        metrics[n]={...t,tps:t.count/seconds,errorRate:data.metrics[n+'_errors'].values.rate};
    });
    return {stdout:JSON.stringify(metrics,null,2)+'\n'};
}
