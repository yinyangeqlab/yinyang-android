package com.yinyangeq.qudelixprobe;

import android.net.Uri;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

/** Reads the website's approved targets and its published AutoEq source index. */
public final class TargetCatalog {
    private static final String SITE="https://yinyangeq.com";
    private static final String INDEX="https://raw.githubusercontent.com/yinyangeqlab/yinyang-eq-lab/main/site/data/autoeq-target-sources.json";
    private static final CookieManager visitor=new CookieManager(null,CookiePolicy.ACCEPT_ORIGINAL_SERVER);
    private static final class WebsiteSessionRequired extends java.nio.file.AccessDeniedException {
        WebsiteSessionRequired(String host){super(host);}
    }
    private final Map<String,JSONObject> curves=new HashMap<>();
    private final boolean automaticWebsiteSession;
    private boolean hadWebsiteTargets;
    private String revision;
    private JSONArray headphones,bundledHeadphones;

    public TargetCatalog(){this(false);}

    public TargetCatalog(boolean automaticWebsiteSession){
        this.automaticWebsiteSession=automaticWebsiteSession;
    }

    public JSONObject headphoneIndex()throws Exception{
        JSONArray entries;
        try{
            entries=new JSONObject(catalogApi("/api/headphone-catalog",8*1024*1024)).getJSONArray("entries");
        }catch(java.nio.file.AccessDeniedException denied){
            if(!automaticWebsiteSession && openAccessEnabled())return new JSONObject().put("needsWebsiteSession",true);
            throw denied;
        }
        JSONArray rows=new JSONArray();
        for(int i=0;i<entries.length();i++){
            JSONObject entry=entries.getJSONObject(i);
            String source=entry.optString("source",""),rig=entry.optString("rig","");
            String credit=source.isEmpty()?rig:rig.isEmpty()?source:source+" · "+rig;
            rows.put(new JSONObject().put("key","headphone:"+i).put("name",entry.getString("name"))
                    .put("credit",credit).put("type",entry.getString("type")));
        }
        headphones=entries;
        return new JSONObject().put("rows",rows);
    }

    public JSONObject headphone(android.content.Context context,String key)throws Exception{
        boolean bundled=key.startsWith("bundled-headphone:");
        if(bundled && bundledHeadphones==null)
            try(InputStream file=context.getAssets().open("headphone-catalog.json")){
                bundledHeadphones=new JSONArray(OfflineFitter.read(file,8*1024*1024));
            }
        JSONArray entries=bundled?bundledHeadphones:headphones;
        if(entries==null)throw new IOException("Search the headphone catalogue again.");
        JSONObject entry=entries.getJSONObject(Integer.parseInt(key.substring(key.indexOf(':')+1)));
        String repository=entry.optString("repository","jaakkopasanen/AutoEq");
        if(!repository.equals("jaakkopasanen/AutoEq") && !repository.equals("JaysAudio/JaysAudio.github.io"))
            throw new IOException("Unsupported measurement source.");
        String base="https://raw.githubusercontent.com/"+repository+(entry.has("repository")?"/main/":"/master/");
        JSONObject result=new JSONObject().put("csv",get(base+Uri.encode(entry.getString("path"),"/"),4000000)).put("column",-1);
        if(entry.has("rightPath"))result.put("rightCsv",get(base+Uri.encode(entry.getString("rightPath"),"/"),4000000));
        return result;
    }

    private String get(String url,int limit)throws Exception{
        return request(url,limit,false);
    }

    private String request(String url,int limit,boolean continueForm)throws Exception{
        URL u=new URL(url);
        HttpURLConnection c=(HttpURLConnection)u.openConnection();
        boolean site=u.getHost().equals("yinyangeq.com");
        try{
            c.setInstanceFollowRedirects(false);c.setUseCaches(false);c.setConnectTimeout(6000);c.setReadTimeout(10000);
            if(site){
                List<String> cookies=visitor.get(u.toURI(),Collections.emptyMap()).get("Cookie");
                if(cookies!=null && !cookies.isEmpty())c.setRequestProperty("Cookie",String.join("; ",cookies));
            }
            if(continueForm){
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(0);
                c.getOutputStream().close();
            }
            int status=c.getResponseCode();
            if(site){
                visitor.put(u.toURI(),c.getHeaderFields());
                // Send browser-style cookies, without obsolete RFC 2965 quoting or attributes.
                for(HttpCookie cookie:visitor.getCookieStore().getCookies())cookie.setVersion(0);
            }
            if(continueForm){
                if(status!=303)throw new IOException("Website session request returned "+status);
                return "";
            }
            if(status==401)throw new WebsiteSessionRequired(u.getHost());
            if(status==403)throw new java.nio.file.AccessDeniedException(u.getHost());
            if(status!=200)throw new IOException("Target service returned "+status);
            try(InputStream in=c.getInputStream()){return OfflineFitter.read(in,limit);}
        }finally{c.disconnect();}
    }
    private String siteApi(String path,int limit)throws Exception{
        return get(SITE+path,limit);
    }

    private String catalogApi(String path,int limit)throws Exception{
        if(!automaticWebsiteSession)return siteApi(path,limit);
        synchronized(visitor){
            try{
                return siteApi(path,limit);
            }catch(WebsiteSessionRequired missing){
                continueToWebsite();
                return siteApi(path,limit);
            }
        }
    }

    private boolean openAccessEnabled()throws Exception{
        return !new JSONObject(siteApi("/api/invite-system",4096)).getBoolean("enabled");
    }

    public void continueToWebsite()throws Exception{
        if(!openAccessEnabled())throw new IOException("The live website catalog requires an invitation.");
        // The public visitor session is also used by the Phone EQ catalog when it needs live data.
        request(SITE+"/access?return_to=%2Fshootout",0,true);
    }

    private Map<String,Integer> globalRanks()throws Exception{
        JSONObject research=new JSONObject(siteApi("/api/research",8*1024*1024));
        JSONArray rows=research.getJSONObject("allFitters").getJSONObject("all").getJSONArray("rows");
        Map<String,Integer> ranks=new HashMap<>();
        for(int i=0;i<rows.length();i++)ranks.put(rows.getJSONObject(i).getString("id"),i+1);
        return ranks;
    }

    private static JSONObject row(String key,String id,String name,String credit)throws JSONException{
        return new JSONObject().put("key",key).put("id",id).put("name",name).put("credit",credit);
    }

    public JSONObject index()throws Exception{
        JSONArray rows=new JSONArray();Map<String,JSONObject> next=new HashMap<>();
        String nextRevision=null;
        boolean website=false,sources=false,ranked=false,needsWebsiteSession=false;
        try{
            JSONArray targets=new JSONArray(catalogApi("/api/targets",12*1024*1024));
            for(int i=0;i<targets.length();i++){
                JSONObject t=targets.getJSONObject(i);JSONArray points=t.optJSONArray("points");
                if(points==null || points.length()<2 || points.length()>20000)continue;
                String id=t.getString("id"),key="site:"+id;
                next.put(key,new JSONObject().put("points",points));
                rows.put(row(key,id,t.getString("name"),t.optString("creator")));
            }website=true;
        }catch(java.nio.file.AccessDeniedException denied){
            try{
                needsWebsiteSession=!automaticWebsiteSession && openAccessEnabled();
            }catch(Exception ignored){}
        }catch(Exception ignored){}
        if(automaticWebsiteSession && hadWebsiteTargets && !website)
            throw new IOException("Could not refresh website targets. Showing the last loaded list.");
        try{
            JSONObject catalog=new JSONObject(get(INDEX,512000));String rev=catalog.getString("revision");
            if(!rev.matches("[a-f0-9]{40}"))throw new IOException("Invalid catalogue revision.");
            JSONArray entries=catalog.getJSONArray("entries");
            for(int i=0;i<entries.length();i++){
                JSONObject t=entries.getJSONObject(i);if("conversion".equals(t.optString("kind")))continue;
                String file=t.getString("file"),hash=t.getString("sha256");
                if(!hash.matches("[a-f0-9]{64}")||file.contains("/")||!file.endsWith(".csv"))continue;
                String builtIn=t.optString("builtInId","");
                if(!builtIn.isEmpty() && next.containsKey("site:"+builtIn))continue;
                JSONArray cols=t.optJSONArray("columns");
                JSONArray shared=t.optJSONArray("shared");
                for(int k=0;k<(cols==null?1:cols.length());k++){
                    String key=hash+":"+k,name=cols==null?t.optString("name",file.substring(0,file.length()-4)):cols.getString(k)+" (combined table)";
                    JSONObject variant=shared==null?null:shared.optJSONObject(k);
                    String localId="autoeq-local-"+hash.substring(0,32)+"-"+k;
                    String id=variant!=null?variant.getString("id"):builtIn.isEmpty()?localId:builtIn;
                    next.put(key,new JSONObject().put("file",file).put("hash",hash).put("column",cols==null?-1:k));
                    rows.put(row(key,id,name,t.optString("credit")).put("localId",localId));
                }
            }nextRevision=rev;sources=true;
        }catch(Exception ignored){}
        if(!sources && !website && !needsWebsiteSession)throw new IOException("Target index unavailable. Try again.");
        try{
            Map<String,Integer> ranks=needsWebsiteSession || automaticWebsiteSession && !website
                    ?Collections.emptyMap():globalRanks();
            for(int i=0;i<rows.length();i++){
                JSONObject entry=rows.getJSONObject(i);
                Integer rank=ranks.get(entry.getString("id"));
                if(rank!=null)entry.put("globalRank",rank);
            }
            ranked=!needsWebsiteSession && (!automaticWebsiteSession || website);
        }catch(Exception ignored){}
        hadWebsiteTargets=website;
        revision=nextRevision;
        curves.clear();curves.putAll(next);
        return new JSONObject().put("rows",rows).put("partial",!sources||!website).put("websiteAvailable",website)
                .put("needsWebsiteSession",needsWebsiteSession).put("ranked",ranked);
    }
    public JSONObject curve(String key)throws Exception{
        JSONObject t=curves.get(key);if(t==null)throw new IOException("Search the catalogue again.");
        if(t.has("points"))return t;
        String csv=get("https://raw.githubusercontent.com/jaakkopasanen/AutoEq/"+revision+"/targets/"+Uri.encode(t.getString("file")),200000);
        if(!OfflineFitter.hash(csv).equals(t.getString("hash")))throw new IOException("Target file differs from the published index.");
        return new JSONObject().put("csv",csv).put("column",t.getInt("column"));
    }
}
