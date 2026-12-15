package lite;
import java.util.*;
import org.bson.*;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.index.IndexOptions;
import static lite.Mapping.*;
public class Checks {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static RawBsonDocument doc(String json){return RawBsonDocument.parse(json);}
    static void put(Engine engine,String json,int count)throws Exception {
        var encoded=new BsonString(Base64.getEncoder().encodeToString(bytes(doc(json))));
        var response=engine.run(new BsonDocument("documents",new BsonArray(List.of(encoded))));
        check(response.getInt32("count").getValue()==count,"Unexpected live count "+response);
    }
    static void hits(Engine engine,String query,int n)throws Exception {
        var result=engine.run(new BsonDocument("query",BsonDocument.parse(query)));
        check(result.getInt32("total").getValue()==n,query+" -> "+result);
    }
    public static void main(String[] args)throws Exception{
        String json="""
        {_id:1,title:"Blue lake",tags:["lake","hill"],location:[{city:"Paris"},{city:"Lyon"}],
        open:true,x:null,nums:[-4,2.5],when:{$date:"2025-04-10T00:00:00Z"},ref:{$oid:"507f1f77bcf86cd799439011"}}
        """;
        try(var engine=new Engine(doc("{mappings:{dynamic:true}}"))){
            var d=engine.mapping.convert(doc(json));
            check(d.getBinaryValue(ID).equals(new BytesRef(bytes(doc("{_id:1}")))),"ID encoding");
            check(d.getField("$type:string/title").fieldType().indexOptions()==IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS,"offsets");
            check(d.getFields("$type:string/location.city").length==2,"nested array");
            check(d.getBinaryValue("$type:boolean/open").utf8ToString().equals("T"),"boolean");
            check(d.getFields("$type:doubleMultiple/nums").length==2,"numeric array");
            check(d.getField("$type:dateV2/when")!=null,"date");
            put(engine,json,1);
            put(engine,json,1);
            hits(engine,"{text:{path:'location.city',query:'paris'}}",1);
            hits(engine,"{phrase:{path:'title',query:'blue lake'}}",1);
            hits(engine,"{equals:{path:'ref',value:{$oid:'507f1f77bcf86cd799439011'}}}",1);
            hits(engine,"{equals:{path:'x',value:null}}",1);
            hits(engine,"{range:{path:'nums',gte:-4,lt:-3}}",1);
            hits(engine,"{range:{path:'when',gt:{$date:'2025-04-10T00:00:00Z'}}}",0);
            hits(engine,"{compound:{must:[{text:{path:'tags',query:'hill'}}],filter:[{equals:{path:'open',value:true}}]}}",1);
            put(engine,"{_id:1,title:'Red sea'}",1);
            hits(engine,"{exists:{path:'open'}}",0);
            hits(engine,"{text:{path:'title',query:'blue'}}",0);
            put(engine,"{_id:'1',title:'Blue lake'}",2);
            hits(engine,"{text:{path:'title',query:'blue'}}",1);
        }
        try(var engine=new Engine(doc("{mappings:{dynamic:false,fields:{title:[{type:'string'},{type:'token',normalizer:'lowercase'}],location:{type:'document',fields:{city:{type:'string'}}}}}}"))){
            put(engine,json,1);
            hits(engine,"{equals:{path:'title',value:'BLUE LAKE'}}",1);
            hits(engine,"{text:{path:'location.city',query:'lyon'}}",1);
            hits(engine,"{exists:{path:'tags'}}",0);
        }
        System.out.println("Lucene field, mapping, upsert and search checks passed");
    }
}
