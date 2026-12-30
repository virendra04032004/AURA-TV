import type { EntertainmentTitle, ProviderAvailability } from "../types";
import { CATALOGUE } from "./catalogue";
import { catalogueForRequest } from "./watchmode";

export const AUTO_ATTRIBUTION = "Streaming Availability API by Movie of the Night (https://www.movieofthenight.com/about/api).";
const DAY = 86400000;
export const AUTO_TTL = 25 * DAY;
const REFRESH = 16 * DAY;
const STATE = "aura-auto-state-v1";
const WM_STATE = "aura-auto-wm-state-v1";
const WM_SNAPSHOT = "aura-auto-wm-seed-v1";
const ART_STATE = "aura-auto-seed-art-v1";
// MOTN's image guide guarantees URL validity for at least one year. Cache
// only URLs and a timestamp (not source data or Watchmode availability).
// Refresh within six months; Watchmode metadata/availability keeps its 25-day TTL.
const ART_TTL = 180 * DAY;
const names: Record<string, [string,string]> = {
  netflix:["netflix","Netflix"], hotstar:["jiohotstar","JioHotstar"],
  prime:["prime-video","Prime Video"], sonyliv:["sony-liv","Sony LIV"],
  zee5:["zee5","ZEE5"], crunchyroll:["crunchyroll","Crunchyroll"],
};
const LANGS = ["en","hi","ja","ko"];
type KV = {
  get(key: string, type: "json"): Promise<unknown>;
  put(key: string, value: string, options?: {expirationTtl?: number}): Promise<void>;
  delete(key: string): Promise<void>;
};
export type AutoEnv = { AURA_WATCHMODE?: KV; AURA_MOTN_KEY?: string; WATCHMODE_API_KEY?: string; AURA_MOTN_DAILY_LIMIT?: string; AURA_AUTO_ARTWORK?: string };
type Obj = Record<string, any>;
function obj(v: unknown): Obj | null { return v && typeof v === "object" && !Array.isArray(v) ? v as Obj : null; }
function str(v: unknown, max=256): string | null { return typeof v === "string" && v.trim() ? v.trim().slice(0,max) : null; }
function integer(v: unknown): number | null { return Number.isSafeInteger(v) && Number(v)>0 ? Number(v) : null; }
function fresh(checked: unknown, now: number, ttl=AUTO_TTL): boolean {
  if (typeof checked !== "string") return false;
  const t=Date.parse(checked);
  return Number.isFinite(t) && t<=now && now-t<ttl;
}
function normal(s: string): string { const lower=s.toLowerCase(); return /^[\x00-\x7F]*$/.test(lower)?lower.replace(/[^a-z0-9]/g,""):lower.normalize("NFKD").replace(/\p{M}/gu,"").replace(/[^\p{L}\p{N}]/gu,""); }
function identity(t: EntertainmentTitle, title=t.title): string {
  return [normal(title),t.releaseYear,t.contentType,t.originalLanguage].join("|");
}
type Group = { id:string; service:string; lang:string; kind:"movie"|"series"; pages:number; recent?:boolean };
export const GROUPS: Group[] = [];
// Interleave priority services, languages and films/series. First page is published
// as soon as a group is complete; Netflix/JioHotstar receive the greatest depth.
for (const lang of LANGS) {
  for (const kind of ["movie","series"] as const) {
    for (const service of ["netflix","hotstar","prime","zee5","sonyliv"]) {
      if (["zee5","sonyliv"].includes(service) && !["hi","en"].includes(lang)) continue;
      GROUPS.push({id:`${service}-${lang}-${kind}`,service,lang,kind,
        pages: service==="netflix"||service==="hotstar" ? (kind==="movie"?4:2) : (service==="prime"?(kind==="movie"?2:1):2)});
      if(service==="netflix"||service==="hotstar") GROUPS.push({id:`${service}-${lang}-${kind}-recent`,service,lang,kind,pages:1,recent:true});
    }
  }
}
const keyFor=(g:Group)=>"aura-auto-motn-v1:"+g.id;
const genreMap:Record<string,string> = {
  scifi:"sci-fi", sciencefiction:"sci-fi", history:"historical", biography:"historical", 
  documentary:"documentary", animation:"animation", action:"action", adventure:"adventure",
  comedy:"comedy", crime:"crime", drama:"drama", fantasy:"fantasy", horror:"horror", 
  mystery:"mystery", romance:"romance", thriller:"thriller", western:"western",
  family:"family", music:"music", sport:"sport", war:"historical",
};
function poster(v:unknown): string|null {
  if (typeof v !== "string" || v.length > 2048) return null;
  try { const u=new URL(v); return u.protocol==="https:" && !u.username && !u.password &&
    !u.pathname.toLowerCase().endsWith(".svg") ? u.href:null; } catch { return null; }
}
function imageFromSet(raw: unknown, widths: string[]): string|null {
  const set=obj(raw);
  if(!set)return null;
  for(const width of widths){
    const url=poster(set[width]);
    if(url)return url;
  }
  return null;
}
const vertical=(r:Obj)=>imageFromSet(r.imageSet?.verticalPoster,["w480","w360","w600","w240","w720"]);
const horizontal=(r:Obj)=>imageFromSet(r.imageSet?.horizontalBackdrop,["w720","w480","w1080","w360","w1440"]);
// The show response does not expose original language. The documented
// show_original_language query is the evidence for this field.
export function convertShow(raw: unknown, g:Group, checkedAt:string, artwork:boolean): EntertainmentTitle|null {
  const r=obj(raw);
  if (!r || r.showType!==g.kind || (r.originalLanguage && r.originalLanguage!==g.lang)) return null;
  const title=str(r.title), originalTitle=str(r.originalTitle) ?? title;
  const year=integer(g.kind==="movie"?r.releaseYear:r.firstAirYear);
  if (!title || !originalTitle || !year || year<1888 || year>new Date().getUTCFullYear()+1) return null;
  const rawId=str(r.id), imdb=str(r.imdbId);
  const id=imdb && /^tt[0-9]+$/.test(imdb) ? imdb : rawId && /^[a-zA-Z0-9_/-]+$/.test(rawId) ? rawId.replace(/\//g,"-") : null;
  if (!id || !Array.isArray(r.genres) || !Array.isArray(r.streamingOptions?.in)) return null;
  const providers:ProviderAvailability[]=[];
  const seen=new Set<string>();
  for (const p of r.streamingOptions.in) {
    const sid=p?.service?.id;
    if (typeof sid!=="string" || !Object.hasOwn(names,sid) || p.type!=="subscription" || p.addon) continue;
    if (typeof p.expiresOn==="number" && p.expiresOn * 1000 <= Date.parse(checkedAt)) continue;
    const [providerId,providerName]=names[sid];
    if (seen.has(providerId)) continue;
    seen.add(providerId);
    providers.push({providerId,providerName,region:"IN",availability:"SUBSCRIPTION",verified:true,
      source:"MOVIE_OF_THE_NIGHT",checkedAt,
      availableUntil:typeof p.expiresOn==="number" && Number.isFinite(p.expiresOn) && p.expiresOn>0 && p.expiresOn<4102444800 ? new Date(p.expiresOn*1000).toISOString():undefined});
  }
  if (!seen.has(names[g.service][0])) return null;
  const genres=[...new Set<string>(r.genres.map((x:any)=>genreMap[normal(String(x?.id??x?.name??""))]).filter(Boolean))];
  const rating=typeof r.rating==="number" && Number.isFinite(r.rating) && r.rating>0 && r.rating<=100 ? r.rating/10:null;
  const result:EntertainmentTitle = {
    id:"auto-"+id+"-"+g.kind,title,originalTitle,contentType:g.kind==="movie"?"MOVIE":"SERIES",
    originalLanguage:g.lang,genres,isAnime:g.lang==="ja" && genres.includes("animation"),releaseYear:year,
    synopsis:str(r.overview,1400),posterUrl:artwork?vertical(r):null,
    backdropUrl:artwork?horizontal(r):null,
    rating,ratingSource:rating===null?null:"Movie of the Night",popularity:null,
    runtimeMinutes:integer(r.runtime),seasons:integer(r.seasonCount),episodes:integer(r.episodeCount),
    providers,metadataSource:"MOVIE_OF_THE_NIGHT",
  };
  // Resolve exact base matches at ingestion, never for every television request.
  const matches=[identity(result),identity(result,result.originalTitle)].map(k=>seedIdentities().get(k)).filter((x):x is string=>typeof x==="string"&&x.length>0);
  const unique=[...new Set(matches)];
  if(unique.length===1) result.id=unique[0];
  return result;
}
let seedIndex:Map<string,string>|undefined;
function seedIdentities():Map<string,string>{
  if(seedIndex) return seedIndex;
  const index=new Map<string,string>();
  for(const t of CATALOGUE) for(const k of new Set([identity(t),identity(t,t.originalTitle)])){
    const old=index.get(k); if(old===undefined)index.set(k,t.id);else if(old!==t.id)index.set(k,"");
  }
  seedIndex=index;return index;
}
type Snapshot={schema:1;checkedAt:string; rows:EntertainmentTitle[]};
function safeSnapshot(raw:unknown, now:number): EntertainmentTitle[] {
  const r=obj(raw);
  if (!r || r.schema!==1 || !fresh(r.checkedAt,now) || !Array.isArray(r.rows)) return [];
  return r.rows.filter((x:any)=>typeof x?.id==="string" &&
    typeof x.title==="string" && LANGS.includes(x.originalLanguage) && Array.isArray(x.genres) && Array.isArray(x.providers))
    .map((x:EntertainmentTitle)=>({...x,providers:x.providers.filter(p=>p.verified && p.region==="IN" &&
      p.availability==="SUBSCRIPTION" && p.source==="MOVIE_OF_THE_NIGHT" && fresh(p.checkedAt,now) && (!p.availableUntil || Date.parse(p.availableUntil)>now))}))
    .filter((x:EntertainmentTitle)=>x.providers.length>0);
}
function mergeProviders(a:ProviderAvailability[], b:ProviderAvailability[]):ProviderAvailability[] {
  const map=new Map(a.map(p=>[p.providerId,p]));
  for (const p of b) {
    const existing=map.get(p.providerId);
    if (!existing || Date.parse(p.checkedAt??"")>=Date.parse(existing.checkedAt??"")) map.set(p.providerId,p);
  }
  return [...map.values()];
}
// Match only by exact normalized title/original title, year, kind and language.
// Preserve all stable base IDs and existing TVmaze data.
export function mergeAuto(base:EntertainmentTitle[], rows:EntertainmentTitle[]):EntertainmentTitle[] {
  const result=[...base];
  const byId=new Map(result.map((t,i)=>[t.id,i]));
  // IDs for base titles were resolved during ingestion. Other titles carry the
  // catalogue provider's stable IMDB/show ID, making this fast on low CPU plans.
  for (const t of rows) {
    let i=byId.get(t.id);
    if (i===undefined) { i=result.length; result.push(t); byId.set(t.id,i); continue; }
    const old=result[i];
    result[i]={...old,providers:mergeProviders(old.providers,t.providers),
      posterUrl:old.posterUrl??t.posterUrl,backdropUrl:old.backdropUrl??t.backdropUrl,
      metadataSources:(!old.posterUrl&&t.posterUrl)?[...new Set([...(old.metadataSources??[]),"MOVIE_OF_THE_NIGHT"])]:old.metadataSources,
      synopsis:old.synopsis&&old.metadataSource!=="WIKIDATA"?old.synopsis:t.synopsis??old.synopsis,
      rating:old.rating??t.rating,ratingSource:old.rating!==null?old.ratingSource:t.ratingSource,
      runtimeMinutes:old.runtimeMinutes??t.runtimeMinutes,seasons:old.seasons??t.seasons,episodes:old.episodes??t.episodes};
    byId.set(t.id,i);
  }
  return result;
}
// Multiple-key KV read; only call on real Workers KV or in tests providing it.
type ArtEntry={checkedAt:string;posterUrl:string|null;backdropUrl:string|null};
function artRows(raw:unknown,now:number):Record<string,ArtEntry>{
  const r=obj(raw); const result:Record<string,ArtEntry>={};
  for(const [id,e] of Object.entries(r??{})){
    if(!obj(e)||!fresh(e.checkedAt,now,e.posterUrl===null?30*DAY:ART_TTL))continue;
    const url=poster(e.posterUrl);
    if(url || e.posterUrl===null)result[id]={checkedAt:e.checkedAt,posterUrl:url,backdropUrl:poster(e.backdropUrl)};
  }
  return result;
}
function applyArt(rows:EntertainmentTitle[], art:Record<string,ArtEntry>):EntertainmentTitle[]{
  return rows.map(t=>{
    const e=art[t.id];
    if(!e?.posterUrl || t.posterUrl)return t;
    return {...t,posterUrl:e.posterUrl,backdropUrl:t.backdropUrl??e.backdropUrl,
      metadataSources:[...new Set([...(t.metadataSources??[]),"MOVIE_OF_THE_NIGHT"])]};
  });
}
export function matchSeedArtwork(seed:EntertainmentTitle,rows:unknown,expectedImdb?:string,now=Date.now()):ArtEntry|null{
  if(!Array.isArray(rows))return null;
  const aliases=new Set([normal(seed.title),normal(seed.originalTitle)]);
  const kind=seed.contentType==="MOVIE"?"movie":"series";
  const matches=rows.filter(r=>r?.showType===kind&&
    (kind==="movie"?r.releaseYear:r.firstAirYear)===seed.releaseYear&&
    (!r.originalLanguage||r.originalLanguage===seed.originalLanguage)&&
    (!expectedImdb||r.imdbId===expectedImdb)&&
    [r.title,r.originalTitle].some(v=>typeof v==="string"&&aliases.has(normal(v))));
  if(matches.length!==1)return null;
  const r=matches[0],url=vertical(r);
  return url?{checkedAt:new Date(now).toISOString(),posterUrl:url,backdropUrl:horizontal(r)}:null;
}
function imdbId(value:unknown):string|undefined {
  return typeof value==="string" && /^tt[0-9]+$/.test(value)?value:undefined;
}
// Harvest artwork already returned by catalogue searches, at no extra network cost.
// Only exact title + year + kind + language matches to a single seed are accepted.
async function collectSeedArt(kv:KV, rows:EntertainmentTitle[],now:number){
  const art=artRows(await kv.get(ART_STATE,"json"),now);
  const seedIds=new Set(CATALOGUE.filter(t=>!t.posterUrl).map(t=>t.id));
  let changed=false;
  for(const t of rows)if(seedIds.has(t.id)&&t.posterUrl){
    art[t.id]={checkedAt:new Date(now).toISOString(),posterUrl:t.posterUrl,backdropUrl:t.backdropUrl};changed=true;
  }
  if(changed)await save(kv,ART_STATE,art,Math.floor(ART_TTL/1000));
}
async function bulk(kv:KV, keys:string[]):Promise<Map<string,unknown>> {
  const getter=kv.get as unknown as (keys:string[], type:"json")=>Promise<Map<string,unknown>>;
  const value=await getter.call(kv,keys,"json");
  return value instanceof Map?value:new Map();
}
export async function readAuto(base:EntertainmentTitle[], kv:KV|undefined, now=Date.now()):Promise<EntertainmentTitle[]> {
  if(!kv) return base;
  try {
    const map=await bulk(kv,[...GROUPS.map(keyFor),WM_SNAPSHOT,ART_STATE]);
    const rows=GROUPS.flatMap(g=>safeSnapshot(map.get(keyFor(g)),now));
    const wm=obj(map.get(WM_SNAPSHOT));
    let seeds=base;
    if (wm?.schema===1 && fresh(wm.checkedAt,now) && obj(wm.entries)) {
      seeds=base.map(t=>{
        const rows=wm.entries[t.id];
        if(!Array.isArray(rows)) return t;
        const providers=rows.filter(p=>p?.source==="WATCHMODE" && p?.region==="IN" && p?.verified===true &&
          p?.availability==="SUBSCRIPTION" && fresh(p.checkedAt,now) &&
          Object.values(names).some(([id])=>id===p.providerId));
        return providers.length?{...t,providers:mergeProviders(t.providers,providers)}:t;
      });
    }
    return applyArt(mergeAuto(seeds,rows),artRows(map.get(ART_STATE),now));
  } catch { return base; }
}
class Stop extends Error { constructor(public code:number, public detail:string="unknown"){super("Upstream unavailable ("+code+")");} }
async function api(base:string,path:string,key:string,params:Record<string,string>={}):Promise<unknown> {
  const url=new URL(path,base);
  for (const [k,v] of Object.entries(params)) url.searchParams.set(k,v);
  let response:Response;
  try { response=await fetch(url,{headers:{"X-API-Key":key,Accept:"application/json","User-Agent":"AURA-Discover/1.8.0"},redirect:"manual",signal:AbortSignal.timeout(20000)}); }
  catch { throw new Stop(0,"Network or fetch failure: "+path); }
  if(!response.ok) throw new Stop(response.status,"HTTP response: "+path);
  try { return await response.json(); } catch {throw new Stop(0,"Invalid JSON: "+path);}
}
type Job={id:string;startedAt:string;page:number;cursor?:string;rows:EntertainmentTitle[]};
type State={day:string;used:number;completed:Record<string,number>;deferred:Record<string,number>;job?:Job;blockedUntil?:number;lastSuccess?:string;lastError?:number};
function day(now:number){return new Date(now).toISOString().slice(0,10);}
function newState(raw:unknown,now:number):State {
  const r=obj(raw);
  const s:State={day:day(now),used:r?.day===day(now)&&Number.isSafeInteger(r.used)?r.used:0,completed:obj(r?.completed)??{},deferred:obj(r?.deferred)??{}};
  if(r?.job && fresh(r.job.startedAt,now) && Array.isArray(r.job.rows) && Number.isSafeInteger(r.job.page)) s.job=r.job;
  if(typeof r?.lastSuccess==="string") s.lastSuccess=r.lastSuccess;
  if(typeof r?.lastError==="number") s.lastError=r.lastError;
  if(typeof r?.blockedUntil==="number") s.blockedUntil=r.blockedUntil;
  return s;
}
async function save(kv:KV,k:string,v:unknown,ttl=25*86400){await kv.put(k,JSON.stringify(v),{expirationTtl:ttl});}
// One page per invocation. Budget is persisted BEFORE upstream work, so a
// failing request also consumes budget. No automatic paid upgrades/retries.
export async function refreshMotn(env:AutoEnv,now=Date.now()):Promise<void> {
  const kv=env.AURA_WATCHMODE,key=env.AURA_MOTN_KEY;
  if(!kv||!key) return;
  const limit=Math.min(12,Math.max(4,Math.floor(Number(env.AURA_MOTN_DAILY_LIMIT)||8)));
  const state=newState(await kv.get(STATE,"json"),now);
  if((state.blockedUntil??0)>now) return;
  const hours=Array.from({length:24},(_,i)=>STATE+":budget:"+day(now)+":"+i);
  const ledger=await bulk(kv,hours);
  const hour=new Date(now).getUTCHours();
  // Read the per-hour ledger, including calls interrupted before state save.
  const spent=[...ledger.values()].filter(v=>v!==null&&v!==undefined).length;
  if(spent>=limit||ledger.get(hours[hour])!=null) return;
  state.used=spent;
  // At most two artwork-only requests under the SAME daily quota. Start with
  // titles that are actually available; never query upstream on client requests.
  if(env.AURA_AUTO_ARTWORK==="1" && (spent===2||spent===6)){
    const art=artRows(await kv.get(ART_STATE,"json"),now);
    const effective=await readAuto(await catalogueForRequest(kv),kv,now);
    const wm=obj(await kv.get(WM_SNAPSHOT,"json"));
    const ids=wm?.schema===1&&fresh(wm.checkedAt,now)?obj(wm.imdbIds):null;
    const target=effective.filter(t=>!t.posterUrl&&!art[t.id])
      .sort((a,b)=>Number(b.providers.some(p=>p.source==="WATCHMODE"))-Number(a.providers.some(p=>p.source==="WATCHMODE")) ||
        Number(b.contentType==="MOVIE")-Number(a.contentType==="MOVIE") ||
        b.providers.length-a.providers.length || ((b.rating??0)-(a.rating??0)) || a.id.localeCompare(b.id))[0];
    if(target){
      await kv.put(hours[hour],"1",{expirationTtl:2*86400});state.used++;
      try{
        const imdb=imdbId(ids?.[target.id])??imdbId(/^auto-(tt[0-9]+)-(?:movie|series)$/.exec(target.id)?.[1]);
        const kind=target.contentType==="MOVIE"?"movie":"series";
        const result=imdb
          ? await api("https://api.movieofthenight.com/v4/","shows/"+imdb,key,{country:"in"})
          : await api("https://api.movieofthenight.com/v4/","shows/search/title",key,{country:"in",title:target.title,show_type:kind});
        if(imdb?!obj(result):!Array.isArray(result))throw new Stop(0,"Artwork response schema");
        const found=matchSeedArtwork(target,imdb?[result]:result,imdb,now);
        art[target.id]=found??{checkedAt:new Date(now).toISOString(),posterUrl:null,backdropUrl:null};
        await save(kv,ART_STATE,art,Math.floor(ART_TTL/1000));
        state.lastSuccess=new Date(now).toISOString();delete state.lastError;
      }catch(e){
        console.warn("MOTN artwork:",e instanceof Stop?e.detail:"Internal failure");
        state.lastError=e instanceof Stop?e.code:0;
        // A genuine 404 or mismatch should not consume the next artwork slot.
        if(e instanceof Stop && e.code===404){
          art[target.id]={checkedAt:new Date(now).toISOString(),posterUrl:null,backdropUrl:null};
          await save(kv,ART_STATE,art,Math.floor(ART_TTL/1000));
        }
        if(e instanceof Stop && [401,403,429].includes(e.code))state.blockedUntil=now+6*3600000;
      }
      await save(kv,STATE,state);return;
    }
  }
  let job=state.job;
  let group=job?GROUPS.find(g=>g.id===job!.id):undefined;
  if(!job||!group){
    group=GROUPS.filter(g=>(state.deferred[g.id]??0)<=now && (!state.completed[g.id]||now-state.completed[g.id]>=REFRESH))
      .sort((a,b)=>(state.completed[a.id]??0)-(state.completed[b.id]??0))[0];
    if(!group) return;
    job={id:group.id,startedAt:new Date(now).toISOString(),page:0,rows:[]};
  }
  state.job=job;
  state.used++;
  // Separate cursor/status write from result write to avoid the KV one-write/sec limit.
  const budgetKey=hours[hour];
  await kv.put(budgetKey,"1",{expirationTtl:2*86400});
  try {
    const params:Record<string,string>={country:"in",catalogs:group.service+".subscription",show_type:group.kind,
      series_granularity:"show",show_original_language:group.lang,rating_min:"55",order_by:"popularity_1year",order_direction:"desc"};
    if(group.recent) params.year_min=String(new Date(now).getUTCFullYear()-2);
    if(job.cursor) params.cursor=job.cursor;
    const r=obj(await api("https://api.movieofthenight.com/v4/","shows/search/filters",key,params));
    if(!r || !Array.isArray(r.shows) || typeof r.hasMore!=="boolean" || (r.hasMore && typeof r.nextCursor!=="string")) throw new Stop(0,"Unexpected MOTN response schema");
    const checkedAt=new Date(now).toISOString();
    const added=r.shows.map((x:unknown)=>convertShow(x,group!,checkedAt,env.AURA_AUTO_ARTWORK==="1"));
    // Empty genuine result is fine. Nonempty response with zero valid titles may
    // indicate schema drift; don't erase a working catalogue on that basis.
    if(r.shows.length && added.every((x:any)=>x===null)) throw new Stop(0,"All titles rejected during conversion");
    if(env.AURA_AUTO_ARTWORK==="1"){try{await collectSeedArt(kv,added.filter((t:EntertainmentTitle|null):t is EntertainmentTitle=>t!==null),now);}catch{console.warn("Seed artwork cache deferred");}}
    const map=new Map(job.rows.map(t=>[t.id,t]));
    for(const t of added) if(t) map.set(t.id,t);
    job.rows=[...map.values()]; job.page++;
    if(!r.hasMore || job.page>=Math.max(1,Math.floor(group.pages*limit/6))){
      const snapshot:Snapshot={schema:1,checkedAt:job.startedAt,rows:job.rows};
      await save(kv,keyFor(group),snapshot,Math.max(60,Math.floor((AUTO_TTL-(now-Date.parse(job.startedAt)))/1000)));
      state.completed[group.id]=now; delete state.job;
    } else {job.cursor=r.nextCursor; state.job=job;}
    state.lastSuccess=checkedAt; delete state.lastError; delete state.blockedUntil;
  } catch(e) {
    state.lastError=e instanceof Stop?e.code:0;
    console.warn("MOTN refresh:",e instanceof Stop?e.detail:"Unexpected internal failure");
    if(state.lastError===400||state.lastError===404||state.lastError===0){
      state.deferred[group.id]=now+DAY; delete state.job;
    } else state.blockedUntil=now+(state.lastError===401||state.lastError===403?DAY:state.lastError===429?6*3600000:3600000);
  }
  await save(kv,STATE,state);
}
// Watchmode complements MOTN with current subscription evidence for all existing
// permanent seed titles. No images, no title-detail data, no fuzzy title matching.
const wmNames:Record<string,string>={netflix:"netflix",jiohotstar:"hotstar",hotstar:"hotstar",disneyhotstar:"hotstar",
  disneyplushotstar:"hotstar",primevideo:"prime",amazonprimevideo:"prime",amazonprime:"prime",
  sonyliv:"sonyliv",zee5:"zee5",crunchyroll:"crunchyroll"};
type WmJob={provider:string;lang:string;kind:"movie"|"tv_series,tv_miniseries"};
const WM_JOBS:WmJob[]=[];
for(const provider of ["crunchyroll","netflix","hotstar","prime","zee5","sonyliv"]) for(const lang of LANGS)
  for(const kind of ["movie","tv_series,tv_miniseries"] as const) WM_JOBS.push({provider,lang,kind});
export async function refreshWatchmode(env:AutoEnv,now=Date.now()):Promise<void>{
  const kv=env.AURA_WATCHMODE,key=env.WATCHMODE_API_KEY;
  if(!kv||!key) return;
  const raw=obj(await kv.get(WM_STATE,"json"));
  const current=raw&&raw.revision===2&&fresh(raw.startedAt,now)&&Number.isSafeInteger(raw.index)&&obj(raw.entries)?raw:null;
  if(raw?.revision===2&&typeof raw?.blockedUntil==="number"&&raw.blockedUntil>now) return;
  if(!current && typeof raw?.completed==="number"&&now-raw.completed<REFRESH) return;
  let s:Obj=current??{revision:2,startedAt:new Date(now).toISOString(),index:0,entries:{},imdbIds:{},sources:null};
  if(!obj(s.imdbIds))s.imdbIds={};
  try {
    const q=obj(await api("https://api.watchmode.com/v1/","status",key));
    if(!q || !Number.isSafeInteger(q.quota)||!Number.isSafeInteger(q.quotaUsed))throw new Stop(0,"Watchmode quota response schema");
    if(q.quota-q.quotaUsed<20){s.lastErrorDetail="Quota reserve reached";s.blockedUntil=now+6*3600000;await save(kv,WM_STATE,s);return;}
    if(!obj(s.sources)) {
      const directory=await api("https://api.watchmode.com/v1/","sources",key,{regions:"IN",types:"sub"});
      if(!Array.isArray(directory)) throw new Stop(0,"Watchmode source directory schema");
      s.sources={};
      for(const row of directory) {
        const p=wmNames[normal(String(row?.name??""))];
        if(p&&Number.isSafeInteger(row?.id)&&row.id>0) (s.sources[p]??=[]).push(row.id);
      }
      if(!Object.keys(s.sources).length) throw new Stop(0,"No recognised subscription sources");
    }
    // Two small provider/language/type jobs per hour. 250 titles per job.
    for(let n=0;n<2&&s.index<WM_JOBS.length;n++){
      const g=WM_JOBS[s.index],ids=s.sources[g.provider];
      if(Array.isArray(ids)&&ids.length){
        const items: any[]=[];
        for(let page=1;page<=2;page++){
          const list=obj(await api("https://api.watchmode.com/v1/","list-titles",key,{regions:"IN",source_types:"sub",
            source_ids:ids.join(","),types:g.kind,languages:g.lang,sort_by:"popularity_desc",page:String(page),limit:"250"}));
          if(!list||!Array.isArray(list.titles)) throw new Stop(0,"Watchmode list response schema");
          items.push(...list.titles);
          if(Number(list.total_pages)<=page||list.titles.length<250)break;
        }
        const [providerId,providerName]=names[g.provider],checkedAt=new Date(now).toISOString();
        const byName=new Map<string,EntertainmentTitle[]>();
        for(const t of CATALOGUE) if(t.originalLanguage===g.lang && t.contentType===(g.kind==="movie"?"MOVIE":"SERIES")){
          for(const name of new Set([normal(t.title),normal(t.originalTitle)])){
            const k=name+"|"+t.releaseYear;
            const bucket=byName.get(k)??[]; bucket.push(t); byName.set(k,bucket);
          }
        }
        for(const row of items) {
          if(typeof row?.title!=="string"||!g.kind.split(",").includes(row.type)) continue;
          const matches=byName.get(normal(row.title)+"|"+row.year);
          if(matches?.length!==1) continue;
          const t=matches[0];
          const imdb=imdbId(row.imdb_id);
          if(imdb){
            // Conflicting matches are not used as cross-provider identifiers.
            const old=s.imdbIds[t.id];
            s.imdbIds[t.id]=old===undefined||old===imdb?imdb:"";
          }
          (s.entries[t.id]??=[]).push({providerId,providerName,region:"IN",availability:"SUBSCRIPTION",
            verified:true,source:"WATCHMODE",checkedAt});
        }
      }
      s.index++;
    }
    if(s.index>=WM_JOBS.length){
      await save(kv,WM_SNAPSHOT,{schema:1,checkedAt:s.startedAt,entries:s.entries,imdbIds:s.imdbIds},Math.max(60,Math.floor((AUTO_TTL-(now-Date.parse(s.startedAt)))/1000)));
      s={revision:2,completed:now,lastSuccess:new Date(now).toISOString(),index:WM_JOBS.length};
    }
    s.lastSuccess=new Date(now).toISOString();delete s.lastError;delete s.lastErrorDetail;delete s.blockedUntil;
  } catch(e){s.lastError=e instanceof Stop?e.code:0;s.lastErrorDetail=e instanceof Stop?e.detail:"Unexpected internal failure";console.warn("Watchmode refresh:",s.lastErrorDetail);s.blockedUntil=now+6*3600000;}
  await save(kv,WM_STATE,s);
}
export async function autoTick(env:AutoEnv,now=Date.now()):Promise<void>{
  // Alternating half-hour jobs keep CPU and external requests small.
  // One source's outage never disables the other.
  if(new Date(now).getUTCMinutes()<30){
    try {await refreshMotn(env,now);} catch {console.warn("AURA catalogue bulk refresh deferred");}
  }else{
    try {await refreshWatchmode(env,now);} catch {console.warn("AURA seed verification deferred");}
  }
}
export async function autoStatus(kv:KV|undefined,now=Date.now()){
  if(!kv)return {enabled:false};
  try{
    const states=await bulk(kv,[STATE,WM_STATE,...GROUPS.map(keyFor),ART_STATE]);
    const s=obj(states.get(STATE)),w=obj(states.get(WM_STATE));
    return {plannedGroups:GROUPS.length,readyGroups:GROUPS.filter(g=>fresh(obj(states.get(keyFor(g)))?.checkedAt,now)).length,
      movieOfTheNight:{lastSuccess:s?.lastSuccess??null,lastError:s?.lastError??null,dailyRequests:s?.day===day(now)?s.used:0},
      seedArtwork:{cached:Object.values(artRows(states.get(ART_STATE),now)).filter(e=>e.posterUrl).length},
      watchmode:{lastSuccess:w?.lastSuccess??null,lastError:w?.lastError??null,lastErrorDetail:w?.lastErrorDetail??null,processedJobs:w?.index??0,plannedJobs:WM_JOBS.length,completedAt:w?.completed?new Date(w.completed).toISOString():null}};
  }catch{return {enabled:false};}
}
