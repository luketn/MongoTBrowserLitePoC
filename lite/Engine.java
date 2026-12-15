package lite;

import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.*;
import org.apache.lucene.search.*;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.bson.*;
import org.bson.json.*;
import static lite.Mapping.*;

public class Engine implements AutoCloseable {
    final Mapping mapping;
    final StandardAnalyzer analyzer=new StandardAnalyzer();
    final ByteBuffersDirectory directory=new ByteBuffersDirectory();
    final IndexWriter writer;
    DirectoryReader reader;
    Engine(BsonDocument definition)throws IOException {
        mapping=new Mapping(definition);
        writer=new IndexWriter(directory,new IndexWriterConfig(analyzer).setMergeScheduler(new SerialMergeScheduler()));
    }
    public void close()throws IOException {
        if(reader!=null)reader.close();
        writer.rollback();
        directory.close();
        analyzer.close();
    }
    BsonDocument run(BsonDocument cmd)throws Exception {
        var response=new BsonDocument();
        if(cmd.containsKey("definition")){
            String runtime=System.getProperty("java.vm.name")+" · Java "+System.getProperty("java.version")
                +" / "+System.getProperty("os.arch")+" · Lucene "+org.apache.lucene.util.Version.LATEST;
            response.put("runtime",new BsonString(runtime));
        }
        if(cmd.containsKey("documents")){
            var batch=cmd.getArray("documents");
            if(reader!=null){reader.close();reader=null;}
            for(var item:batch){
                var source=item.isDocument()
                    ? new RawBsonDocument(item.asDocument(),new org.bson.codecs.BsonDocumentCodec())
                    : new RawBsonDocument(Base64.getDecoder().decode(item.asString().getValue()));
                var doc=mapping.convert(source);
                writer.updateDocument(new Term(ID,doc.getBinaryValue(ID)),doc);
            }
            // Writer statistics can include pending deletions. Refresh once per batch.
            reader=DirectoryReader.open(writer);
            var paths=new BsonArray();
            for(String p:mapping.paths)paths.add(new BsonString(p));
            response.put("paths",paths);
        }
        if(cmd.containsKey("query")){
            var query=new Queries(mapping,analyzer).compile(cmd.getDocument("query"));
            if(reader==null)reader=DirectoryReader.open(writer);
            var searcher=new IndexSearcher(reader);
            var hits=searcher.search(query,10);
            var rows=new BsonArray();
            for(var hit:hits.scoreDocs){
                var source=searcher.storedFields().document(hit.doc).getBinaryValue(SOURCE);
                rows.add(new BsonDocument("score",new BsonDouble(hit.score))
                    .append("explanation",new BsonString(searcher.explain(query,hit.doc).toString()))
                    .append("document",
                    new RawBsonDocument(source.bytes,source.offset,source.length)));
            }
            response.put("rows",rows);
            response.put("total",new BsonInt32(searcher.count(query)));
        }
        return response.append("count",new BsonInt32(reader==null?writer.getDocStats().numDocs:reader.numDocs()));
    }
    public static void main(String[] args)throws Exception {
        var input=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));
        Engine engine=null;
        System.out.println("LITE_READY");
        for(String line;(line=input.readLine())!=null;){
            if(line.equals("quit"))break;
            if(!line.equals("request"))continue;
            try(var f=new FileInputStream("/tmp/request")){
                var cmd=BsonDocument.parse(new String(f.readAllBytes(),StandardCharsets.UTF_8));
                if(cmd.containsKey("definition")){
                    Engine next=new Engine(cmd.getDocument("definition"));
                    if(engine!=null)engine.close();
                    engine=next;
                }
                var result=engine.run(cmd);
                var json=result.toJson(JsonWriterSettings.builder().outputMode(JsonMode.RELAXED).build());
                String data=Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
                for(int i=0;i<data.length();i+=1024)System.out.println("LITE_DATA "+data.substring(i,Math.min(data.length(),i+1024)));
                System.out.println("LITE_DONE");
            }catch(Throwable e){System.out.println("LITE_ERROR "+e);}
            System.out.flush();
        }
        if(engine!=null)engine.close();
    }
}
