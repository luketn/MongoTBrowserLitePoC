package lite;

import java.util.*;
import org.bson.*;
import org.apache.lucene.document.*;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.IndexOptions;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.NumericUtils;
import static org.apache.lucene.document.Field.Store.NO;

final class Mapping {
    static final String ID="$meta/_id", EXISTS="$meta/fieldNames", SOURCE="$storedSource";
    static final BsonDocument EMPTY=new BsonDocument();
    static String field(String type,String path){return "$type:"+type+"/"+path;}
    static String str(BsonDocument d,String key,String fallback){
        return d.getString(key,new BsonString(fallback)).getValue();
    }
    static boolean flag(BsonDocument d,String key,boolean fallback){
        return d.getBoolean(key,BsonBoolean.valueOf(fallback)).getValue();
    }
    static void require(boolean condition,String message){
        if(!condition)throw new IllegalArgumentException(message);
    }
    static void keys(BsonDocument d,String... allowed){
        for(String k:d.keySet())require(Arrays.asList(allowed).contains(k),"Unsupported option: "+k);
    }
    private final Map<String,List<BsonDocument>> fields=new HashMap<>();
    private final Set<String> dynamic=new HashSet<>();
    final Set<String> textPaths=new TreeSet<>();
    final Set<String> paths=new TreeSet<>();

    Mapping(BsonDocument definition){
        keys(definition,"mappings","analyzer","searchAnalyzer");
        for(String k:List.of("analyzer","searchAnalyzer"))
            require(str(definition,k,"lucene.standard").equals("lucene.standard"),"Only lucene.standard is available");
        BsonDocument root=definition.getDocument("mappings");
        keys(root,"dynamic","fields");
        document("",root);
    }
    private void document(String parent,BsonDocument options){
        if(flag(options,"dynamic",false))dynamic.add(parent);
        options.getDocument("fields",EMPTY).forEach((key,value)->{
            require(!key.contains(".")&&!key.isEmpty(),"Use nested document mappings for dotted paths");
            String path=join(parent,key);
            var definitions=new ArrayList<BsonDocument>();
            Set<String> seen=new HashSet<>();
            for(var entry:value.isArray()?value.asArray():List.of(value)){
                var d=entry.asDocument();
                String type=str(d,"type","");
                require(seen.add(type),"Duplicate mapping for "+path);
                switch(type){
                    case "document" -> { keys(d,"type","dynamic","fields");document(path,d); }
                    case "string" -> {
                        keys(d,"type","store","norms","indexOptions","analyzer","searchAnalyzer");
                        for(String k:List.of("analyzer","searchAnalyzer"))
                            require(str(d,k,"lucene.standard").equals("lucene.standard"),"Only lucene.standard is available");
                        stringType(d);
                    }
                    case "token" -> {
                        keys(d,"type","normalizer");
                        require(Set.of("none","lowercase").contains(str(d,"normalizer","none")),"Unknown normalizer");
                    }
                    case "number" -> {
                        keys(d,"type","representation","indexDoubles","indexIntegers");
                        require(Set.of("double","int64").contains(str(d,"representation","double")),"Invalid representation");
                        require(flag(d,"indexDoubles",true)||flag(d,"indexIntegers",true),"Number mapping disabled");
                    }
                    case "objectId","boolean","date","uuid" -> keys(d,"type");
                    default -> throw new IllegalArgumentException("Unsupported mapping: "+type);
                }
                definitions.add(d);
            }
            fields.put(path,definitions);
        });
    }
    BsonDocument option(String path,String type){
        for(var d:fields.getOrDefault(path,List.of()))if(type.equals(str(d,"type","")))return d;
        return EMPTY;
    }
    String normalize(String path,String value){
        return "lowercase".equals(str(option(path,"token"),"normalizer","none"))?value.toLowerCase(Locale.ROOT):value;
    }
    static String join(String parent,String key){return parent.isEmpty()?key:parent+"."+key;}
    static BytesRef id(BsonValue value){
        require(value!=null,"Document needs _id");
        var doc=new RawBsonDocument(new BsonDocument("_id",value),new org.bson.codecs.BsonDocumentCodec());
        return new BytesRef(bytes(doc));
    }
    static byte[] bytes(RawBsonDocument doc){
        var buffer=doc.getByteBuffer();
        byte[] result=new byte[buffer.remaining()];
        buffer.get(result);
        return result;
    }
    Document convert(RawBsonDocument source){
        Document doc=new Document();
        BytesRef id=id(source.get("_id"));
        doc.add(new StringField(ID,id,Field.Store.YES));
        doc.add(new SortedDocValuesField(ID,id));
        doc.add(new StoredField(SOURCE,bytes(source)));
        visit(doc,"",source,false,dynamic.contains(""));
        return doc;
    }
    private void visit(Document doc,String parent,BsonDocument obj,boolean many,boolean auto){
        obj.forEach((key,value)->{
            if(key.contains(".")||key.isEmpty())return;
            String path=join(parent,key);
            var defs=fields.get(path);
            if(defs==null&&!auto)return;
            paths.add(path);
            doc.add(new StringField(EXISTS,path,NO));
            add(doc,path,value,many,defs);
        });
    }
    private void add(Document doc,String path,BsonValue v,boolean many,List<BsonDocument> defs){
        if(v.isArray()){
            for(var item:v.asArray())add(doc,path,item,true,defs);
            return;
        }
        if(v.isNull()){
            String key=field("null",path);
            if(doc.getField(key)==null){
                doc.add(new StringField(key,"N",NO));
                doc.add(new SortedDocValuesField(key,new BytesRef("N")));
            }
            return;
        }
        if(defs==null)scalar(doc,path,v,many,EMPTY);
        else for(var def:defs)scalar(doc,path,v,many,def);
    }
    private void scalar(Document doc,String path,BsonValue v,boolean many,BsonDocument def){
        String actual=switch(v.getBsonType()){
            case DOCUMENT -> "document";
            case BOOLEAN -> "boolean";
            case OBJECT_ID -> "objectId";
            case DATE_TIME -> "date";
            case INT32,INT64,DOUBLE -> "number";
            case STRING -> "string";
            case BINARY -> "uuid";
            default -> "";
        };
        String type=str(def,"type",actual);
        if(!type.equals(actual)&&!(type.equals("token")&&v.isString()))return;
        String key=field(type,path);
        switch(type){
            case "document" -> visit(doc,path,v.asDocument(),many,def==EMPTY||dynamic.contains(path));
            case "string" -> {
                textPaths.add(path);
                doc.add(new Field(key,v.asString().getValue(),stringType(def)));
            }
            case "token" -> exact(doc,key,new BytesRef(normalize(path,v.asString().getValue())));
            case "boolean" -> exact(doc,key,new BytesRef(v.asBoolean().getValue()?"T":"F"));
            case "objectId" -> exact(doc,key,new BytesRef(v.asObjectId().getValue().toByteArray()));
            case "uuid" -> {
                if(v.asBinary().getType()==4&&v.asBinary().getData().length==16)
                    exact(doc,key,new BytesRef(v.asBinary().asUuid().toString()));
            }
            case "date" -> numeric(doc,path,"date",many,v.asDateTime().getValue(),v.asDateTime().getValue());
            case "number" -> {
                if(!flag(def,v.isDouble()?"indexDoubles":"indexIntegers",true))return;
                String repr=str(def,"representation","double");
                long sortable=encode(v,repr);
                double number=v.asNumber().doubleValue();
                long legacy=repr.equals("int64")?v.asNumber().longValue():
                    number<0?NumericUtils.doubleToSortableLong(number)+1:Double.doubleToLongBits(number+0.0);
                numeric(doc,path,repr,many,legacy,sortable);
            }
        }
    }
    static long encode(BsonValue v,String repr){
        if(repr.equals("date"))return v.asDateTime().getValue();
        double x=v.asNumber().doubleValue();
        if(repr.equals("int64"))return Double.isNaN(x)?Long.MIN_VALUE:v.asNumber().longValue();
        return Double.isNaN(x)?Long.MIN_VALUE+1:NumericUtils.doubleToSortableLong(x+0.0);
    }
    private static void numeric(Document doc,String path,String type,boolean many,long legacy,long sortable){
        String key=field(type+(many?"Multiple":""),path);
        doc.add(new LongPoint(key,legacy));
        if(!many)doc.add(new NumericDocValuesField(key,legacy));
        doc.add(new LongField(field(type+"V2",path),sortable,NO));
    }
    private static void exact(Document doc,String key,BytesRef value){
        doc.add(new StringField(key,value,NO));
        doc.add(new SortedSetDocValuesField(key,value));
    }
    private static FieldType stringType(BsonDocument d){
        FieldType t=new FieldType();
        t.setTokenized(true);
        t.setStored(flag(d,"store",true));
        String norms=str(d,"norms","include");
        require(Set.of("include","omit").contains(norms),"Unsupported norms");
        t.setOmitNorms(norms.equals("omit"));
        t.setIndexOptions(switch(str(d,"indexOptions","offsets")){
            case "docs" -> IndexOptions.DOCS;
            case "freqs" -> IndexOptions.DOCS_AND_FREQS;
            case "positions" -> IndexOptions.DOCS_AND_FREQS_AND_POSITIONS;
            case "offsets" -> IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS;
            default -> throw new IllegalArgumentException("Invalid indexOptions");
        });
        t.freeze();
        return t;
    }
}
