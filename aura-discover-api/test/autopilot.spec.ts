import { describe, it, expect } from "vitest";
import { CATALOGUE } from "../src/data/catalogue";
import { convertShow, mergeAuto, readAuto, GROUPS, AUTO_TTL } from "../src/data/autopilot";

const now=Date.parse("2026-12-24T01:00:00Z");
const checkedAt=new Date(now).toISOString();
const group=GROUPS.find(g=>g.service==="netflix"&&g.lang==="en"&&g.kind==="movie")!;
const raw={id:"movie/123",imdbId:"tt99999999",showType:"movie",title:"Fixture Title",originalTitle:"Fixture Title",
  releaseYear:2024,genres:[{id:"thriller"},{id:"scifi"}],rating:78,overview:"Synthetic plot.",
  imageSet:{verticalPoster:{w480:"https://example.com/mock.jpg"},horizontalBackdrop:{w720:"https://example.com/mock.svg"}},
  streamingOptions:{in:[{service:{id:"netflix"},type:"subscription"},
    {service:{id:"hotstar"},type:"rent"},{service:{id:"prime"},type:"addon"},
    {service:{id:"zee5"},type:"subscription"},{service:{id:"netflix"},type:"subscription"}],
    us:[{service:{id:"sonyliv"},type:"subscription"}]}};
describe("Autopilot catalogue",()=>{
  it("converts real schema, excludes rentals, addons and wrong region, normalizes rating and genre",()=>{
    const t=convertShow(raw,group,checkedAt,true)!;
    expect(t.providers.map(p=>p.providerId)).toEqual(["netflix","zee5"]);
    expect(t.rating).toBe(7.8); expect(t.genres).toEqual(["thriller","sci-fi"]);
    expect(t.posterUrl).toBe("https://example.com/mock.jpg"); expect(t.backdropUrl).toBeNull();
    expect(convertShow(raw,group,checkedAt,false)?.posterUrl).toBeNull();
    expect(convertShow({...raw,showType:"series"},group,checkedAt,true)).toBeNull();
    expect(convertShow({...raw,streamingOptions:{us:raw.streamingOptions.in}},group,checkedAt,true)).toBeNull();
  });
  it("deduplicates existing titles and preserves stable identifiers",()=>{
    const base=CATALOGUE[0];
    const t=convertShow({...raw,title:base.title,originalTitle:base.originalTitle,releaseYear:base.releaseYear},group,checkedAt,true)!;
    const rows=mergeAuto([base],[t,t]);
    expect(rows).toHaveLength(1);expect(rows[0].id).toBe(base.id);
    expect(rows[0].providers.some(p=>p.providerId==="netflix")).toBe(true);
  });
  it("does not return expired dynamic snapshots",async()=>{
    const t=convertShow(raw,group,checkedAt,true)!;
    const kv={get:async(keys:string[])=>new Map(keys.map(k=>[k,k.endsWith(group.id)?{schema:1,checkedAt,rows:[t]}:null]))};
    expect((await readAuto([],kv as any,now+1000)).length).toBe(1);
    expect(await readAuto([],kv as any,now+AUTO_TTL)).toEqual([]);
  });
  it("stops expired or rental streaming options from entering recommendations",()=>{
    const changed={...raw,streamingOptions:{in:[{service:{id:"netflix"},type:"subscription",expiresOn:now/1000-1}]}};
    expect(convertShow(changed,group,checkedAt,true)).toBeNull();
  });
});
