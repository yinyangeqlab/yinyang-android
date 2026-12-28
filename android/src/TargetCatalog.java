package com.yinyangeq.qudelixprobe;

import android.content.Context;
import android.net.Uri;
import android.util.AtomicFile;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Reads the website's approved targets and its published AutoEq source index. */
public final class TargetCatalog {
    private static final String SITE="https://yinyangeq.com";
    private static final String INDEX="https://raw.githubusercontent.com/yinyangeqlab/yinyang-eq-lab/main/site/data/autoeq-target-sources.json";
    private static final CookieManager visitor=new CookieManager(null,CookiePolicy.ACCEPT_ORIGINAL_SERVER);
    private static final class WebsiteSessionRequired extends java.nio.file.AccessDeniedException {
        WebsiteSessionRequired(String host){super(host);}
    }
    private static final int WEBSITE_TARGET_LIMIT=12*1024*1024;
    private static final int CACHE_LIMIT=16*1024*1024;
    private static final int SOURCE_LIMIT=200000;
    private final AtomicFile catalogFile,legacyFile;
    private Catalog current,saved;
    private boolean readCache;
    private JSONArray headphones,bundledHeadphones;

    private static final class Catalog {
        final JSONArray rows=new JSONArray();
        final Map<String,JSONObject> curves=new LinkedHashMap<>();
        final Map<String,String> files=new LinkedHashMap<>();
        String revision;
        boolean website,sources,ranked;
        int total;
    }

    public TargetCatalog(Context context){
        File directory=context.getNoBackupFilesDir();
        catalogFile=new AtomicFile(new File(directory,"target-catalog-v2.json"));
        legacyFile=new AtomicFile(new File(directory,"website-targets-v1.json"));
    }

    // The owner's serial catalog executor calls this class. Download workers only return bytes.
    private Catalog savedCatalog(){
        if(!readCache){
            saved=readCatalog(catalogFile);
            if(saved==null)saved=readCatalog(legacyFile);
            readCache=true;
        }
        return saved;
    }

    private Catalog readCatalog(AtomicFile file){
        try(InputStream input=file.openRead()){
            JSONObject data=new JSONObject(OfflineFitter.read(input,CACHE_LIMIT));
            Catalog catalog=new Catalog();
            JSONArray rows=data.getJSONArray("rows");
            JSONObject curves=data.getJSONObject("curves"),files=data.optJSONObject("files");
            if(files!=null){
                Iterator<String> keys=files.keys();
                while(keys.hasNext()){
                    String hash=keys.next(),csv=files.getString(hash);
                    if(!hash.matches("[a-f0-9]{64}") || !OfflineFitter.hash(csv).equals(hash))
                        throw new IOException("Invalid cached source target.");
                    catalog.files.put(hash,csv);
                }
            }
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);
                String key=row.getString("key");
                JSONObject curve=curves.getJSONObject(key);
                if(key.startsWith("site:")){
                    JSONArray points=curve.getJSONArray("points");
                    if(points.length()<2 || points.length()>20000)
                        throw new IOException("Invalid cached website target.");
                }else if(!catalog.files.containsKey(curve.getString("hash")) || curve.getInt("column") < -1){
                    throw new IOException("Missing cached source target.");
                }
                catalog.rows.put(row);
                catalog.curves.put(key,curve);
            }
            catalog.website=data.optBoolean("website",true);
            catalog.sources=data.optBoolean("sources");
            catalog.ranked=data.optBoolean("ranked");
            catalog.total=Math.max(rows.length(),data.optInt("total",rows.length()));
            return catalog;
        }catch(Exception unreadable){
            return null;
        }
    }

    private void saveAvailable(Catalog catalog)throws JSONException{
        Catalog available=new Catalog();
        available.website=catalog.website;
        available.sources=catalog.sources;
        available.ranked=catalog.ranked;
        available.total=catalog.total;
        for(int i=0;i<catalog.rows.length();i++){
            JSONObject row=catalog.rows.getJSONObject(i);
            String key=row.getString("key");
            JSONObject curve=catalog.curves.get(key);
            if(!curve.has("points")){
                String hash=curve.getString("hash"),csv=catalog.files.get(hash);
                if(csv==null)continue;
                available.files.put(hash,csv);
            }
            available.rows.put(row);
            available.curves.put(key,curve);
        }

        // A partial refresh can improve the snapshot, but must not discard a more complete one.
        Catalog previous=savedCatalog();
        boolean complete=catalog.website && catalog.sources && available.rows.length()==catalog.total;
        if(previous!=null && !complete && (previous.website && !available.website
                || previous.rows.length()>available.rows.length()))return;
        byte[] data=new JSONObject().put("rows",available.rows).put("curves",new JSONObject(available.curves))
                .put("files",new JSONObject(available.files)).put("ranked",available.ranked)
                .put("website",available.website).put("sources",available.sources).put("total",available.total)
                .toString().getBytes(StandardCharsets.UTF_8);
        if(data.length>CACHE_LIMIT)return;
        FileOutputStream output=null;
        try{
            output=catalogFile.startWrite();
            output.write(data);
            catalogFile.finishWrite(output);
            saved=readCatalog(catalogFile);
            if(saved==null)saved=previous;
        }catch(IOException failure){
            if(output!=null)catalogFile.failWrite(output);
        }
    }

    private JSONObject reply(Catalog catalog,boolean cached)throws JSONException{
        JSONArray rows=new JSONArray();
        Catalog offline=savedCatalog();
        int offlineCount=0;
        for(int i=0;i<catalog.rows.length();i++){
            JSONObject row=new JSONObject(catalog.rows.getJSONObject(i).toString());
            boolean downloaded=offline!=null && offline.curves.containsKey(row.getString("key"));
            if(downloaded)offlineCount++;
            rows.put(row.put("offline",downloaded));
        }
        return new JSONObject().put("rows",rows).put("cached",cached).put("websiteAvailable",catalog.website)
                .put("partial",!catalog.sources||!catalog.website).put("ranked",catalog.ranked)
                .put("offlineCount",offlineCount).put("total",catalog.total);
    }

    private JSONObject cachedIndex()throws JSONException{
        Catalog catalog=savedCatalog();
        if(catalog==null)return new JSONObject().put("rows",new JSONArray()).put("offlineCount",0).put("total",0);
        current=catalog;
        return reply(catalog,true);
    }

    public JSONObject headphoneIndex()throws Exception{
        JSONArray entries=new JSONObject(catalogApi("/api/headphone-catalog",8*1024*1024)).getJSONArray("entries");
        JSONArray rows=new JSONArray();
        for(int i=0;i<entries.length();i++){
            JSONObject entry=entries.getJSONObject(i);
            String source=optionalString(entry,"source"),rig=optionalString(entry,"rig");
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

    private static String optionalString(JSONObject entry,String key) {
        return entry.isNull(key)?"":entry.optString(key);
    }

    public JSONObject target(String key,boolean connected)throws Exception{
        if(key.isEmpty())return connected?index():cachedIndex();
        Catalog catalog=connected?current:savedCatalog();
        JSONObject curve=catalog==null?null:catalog.curves.get(key);
        if(curve==null)throw new IOException(connected?"Search the catalog again.":"Download this target while online first.");
        if(curve.has("points"))return curve;
        String hash=curve.getString("hash"),csv=catalog.files.get(hash);
        if(csv==null && connected){
            csv=downloadSource(catalog.revision,curve);
            catalog.files.put(hash,csv);
            saveAvailable(catalog);
        }
        if(csv==null)throw new IOException("Download this target while online first.");
        return new JSONObject().put("csv",csv).put("column",curve.getInt("column"));
    }

    private String get(String url,int limit)throws Exception{
        // GitHub sometimes answers 5xx for a moment. Wait and ask again, as the website does.
        if(url.startsWith("https://raw.githubusercontent.com/"))for(long wait:new long[]{700,2000})
            try{return request(url,limit,false);}catch(ServiceBusy busy){Thread.sleep(wait);}
        return request(url,limit,false);
    }

    private static final class ServiceBusy extends IOException {
        ServiceBusy(int status){super("Service returned "+status);}
    }

    /** What to tell the listener when a request fails while online. */
    public static String problem(String key){
        if(key.contains("headphone:"))return "Could not load this measurement. Try again.";
        return key.isEmpty()?"Could not load the target list. Try again.":"Could not load this target. Try again.";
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
            if(status>=500)throw new ServiceBusy(status);
            if(status!=200)throw new IOException("Target service returned "+status);
            try(InputStream in=c.getInputStream()){return OfflineFitter.read(in,limit);}
        }finally{c.disconnect();}
    }
    private String siteApi(String path,int limit)throws Exception{
        return get(SITE+path,limit);
    }

    private String catalogApi(String path,int limit)throws Exception{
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

    private void continueToWebsite()throws Exception{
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

    private void loadWebsite(Catalog catalog)throws Exception{
        JSONArray targets=new JSONArray(catalogApi("/api/targets",WEBSITE_TARGET_LIMIT));
        for(int i=0;i<targets.length();i++){
            JSONObject t=targets.getJSONObject(i);JSONArray points=t.optJSONArray("points");
            if(points==null || points.length()<2 || points.length()>20000)continue;
            String id=t.getString("id"),key="site:"+id;
            catalog.curves.put(key,new JSONObject().put("points",points));
            catalog.rows.put(row(key,id,t.getString("name"),optionalString(t,"creator")));
        }
        if(targets.length()>0 && catalog.rows.length()==0)throw new IOException("No compatible website targets.");
        catalog.website=true;
    }

    private void loadSources(Catalog catalog)throws Exception{
        JSONObject index=new JSONObject(get(INDEX,512000));
        String rev=index.getString("revision");
        if(!rev.matches("[a-f0-9]{40}"))throw new IOException("Invalid catalog revision.");
        Catalog sources=new Catalog();
        JSONArray entries=index.getJSONArray("entries");
        for(int i=0;i<entries.length();i++){
            JSONObject t=entries.getJSONObject(i);if("conversion".equals(t.optString("kind")))continue;
            String file=t.getString("file"),hash=t.getString("sha256");
            if(!hash.matches("[a-f0-9]{64}") || file.contains("/") || !file.endsWith(".csv"))continue;
            String builtIn=t.optString("builtInId","");
            if(!builtIn.isEmpty() && catalog.curves.containsKey("site:"+builtIn))continue;
            JSONArray cols=t.optJSONArray("columns"),shared=t.optJSONArray("shared");
            for(int k=0;k<(cols==null?1:cols.length());k++){
                String key=hash+":"+k,name=cols==null?t.optString("name",file.substring(0,file.length()-4)):cols.getString(k)+" (combined table)";
                if(sources.curves.containsKey(key))continue;
                JSONObject variant=shared==null?null:shared.optJSONObject(k);
                String localId="autoeq-local-"+hash.substring(0,32)+"-"+k;
                String id=variant!=null?variant.getString("id"):builtIn.isEmpty()?localId:builtIn;
                sources.curves.put(key,new JSONObject().put("file",file).put("hash",hash).put("column",cols==null?-1:k));
                sources.rows.put(row(key,id,name,optionalString(t,"credit")).put("localId",localId));
            }
        }
        for(int i=0;i<sources.rows.length();i++)catalog.rows.put(sources.rows.getJSONObject(i));
        catalog.curves.putAll(sources.curves);
        catalog.revision=rev;
        catalog.sources=true;
    }

    private String downloadSource(String revision,JSONObject curve)throws Exception{
        String csv=get("https://raw.githubusercontent.com/jaakkopasanen/AutoEq/"+revision+"/targets/"
                +Uri.encode(curve.getString("file")),SOURCE_LIMIT);
        if(!OfflineFitter.hash(csv).equals(curve.getString("hash")))
            throw new IOException("Target file differs from the published index.");
        return csv;
    }

    private void downloadSources(Catalog catalog,Catalog previous)throws JSONException{
        Map<String,Callable<String>> jobs=new LinkedHashMap<>();
        for(JSONObject curve:catalog.curves.values()){
            if(curve.has("points"))continue;
            String hash=curve.getString("hash");
            String cached=previous==null?null:previous.files.get(hash);
            if(cached!=null)catalog.files.put(hash,cached);
            else jobs.putIfAbsent(hash,()->downloadSource(catalog.revision,curve));
        }
        if(jobs.isEmpty())return;
        ExecutorService workers=Executors.newFixedThreadPool(Math.min(6,jobs.size()));
        try{
            List<Future<String>> downloads=workers.invokeAll(jobs.values(),15,TimeUnit.SECONDS);
            int i=0;
            for(String hash:jobs.keySet()){
                Future<String> download=downloads.get(i++);
                if(download.isCancelled())continue;
                try{catalog.files.put(hash,download.get());}catch(ExecutionException unavailable){}
            }
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
        }finally{workers.shutdownNow();}
    }

    private JSONObject index()throws Exception{
        Catalog previous=savedCatalog(),catalog=new Catalog();
        try{
            loadWebsite(catalog);
        }catch(Exception unavailable){
            if(previous!=null && previous.website)return cachedIndex();
            catalog=new Catalog();
        }
        try{
            loadSources(catalog);
        }catch(Exception unavailable){
            if(previous!=null && previous.sources)return cachedIndex();
            if(!catalog.website)throw new IOException("Target index unavailable. Try again.",unavailable);
        }
        catalog.total=catalog.rows.length();
        if(catalog.website)try{
            Map<String,Integer> ranks=globalRanks();
            for(int i=0;i<catalog.rows.length();i++){
                JSONObject entry=catalog.rows.getJSONObject(i);
                Integer rank=ranks.get(entry.getString("id"));
                if(rank!=null)entry.put("globalRank",rank);
            }
            catalog.ranked=true;
        }catch(Exception unavailable){}
        downloadSources(catalog,previous);
        saveAvailable(catalog);
        current=catalog;
        return reply(catalog,false);
    }
}
