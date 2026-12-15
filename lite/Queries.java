package lite;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.document.LongPoint;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.*;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.QueryBuilder;
import org.bson.*;
import java.util.*;
import static lite.Mapping.*;

record Queries(Mapping mapping,Analyzer analyzer) {
    Query compile(BsonDocument spec){
        require(spec.size()==1,"Expected one search operator");
        String op=spec.getFirstKey();
        var d=spec.getDocument(op);
        if(op.equals("compound")){
            keys(d,"must","mustNot","filter","should","minimumShouldMatch");
            var b=new BooleanQuery.Builder();
            for(String name:List.of("must","mustNot","filter","should")){
                if(!d.containsKey(name))continue;
                var occur=switch(name){
                    case "must" -> BooleanClause.Occur.MUST;
                    case "mustNot" -> BooleanClause.Occur.MUST_NOT;
                    case "filter" -> BooleanClause.Occur.FILTER;
                    default -> BooleanClause.Occur.SHOULD;
                };
                var v=d.get(name);
                for(var clause:v.isArray()?v.asArray():List.of(v))b.add(compile(clause.asDocument()),occur);
            }
            if(d.size()==1&&d.containsKey("mustNot"))b.add(new MatchAllDocsQuery(),BooleanClause.Occur.FILTER);
            if(d.containsKey("minimumShouldMatch"))b.setMinimumNumberShouldMatch(d.getNumber("minimumShouldMatch").intValue());
            return b.build();
        }
        var paths=d.get("path");
        require(paths!=null,"Missing path");
        if(op.equals("text")||op.equals("phrase")){
            keys(d,"path","query",op.equals("text")?"matchCriteria":"slop");
            var list=new LinkedHashSet<String>();
            if(paths.isArray())for(var p:paths.asArray())list.add(p.asString().getValue());
            else if(paths.isDocument()&&paths.asDocument().equals(new BsonDocument("wildcard",new BsonString("*"))))
                list.addAll(mapping.textPaths);
            else list.add(paths.asString().getValue());
            var builder=new QueryBuilder(analyzer);
            var any=new BooleanQuery.Builder();
            String criteria=str(d,"matchCriteria","any");
            require(Set.of("any","all").contains(criteria),"Invalid matchCriteria");
            for(String path:list){
                String key=field("string",path);
                String text=d.getString("query").getValue();
                Query q=op.equals("phrase")?builder.createPhraseQuery(key,text,d.getNumber("slop",new BsonInt32(0)).intValue()):
                    builder.createBooleanQuery(key,text,criteria.equals("all")?BooleanClause.Occur.MUST:BooleanClause.Occur.SHOULD);
                if(q!=null)any.add(q,BooleanClause.Occur.SHOULD);
            }
            return any.build();
        }
        String p=paths.asString().getValue();
        return switch(op){
            case "exists" -> {keys(d,"path");yield new ConstantScoreQuery(new TermQuery(new Term(EXISTS,p)));}
            case "equals" -> {keys(d,"path","value");yield new ConstantScoreQuery(equal(p,d.get("value")));}
            case "range" -> {
                keys(d,"path","gte","gt","lte","lt");
                require(!(d.containsKey("gte")&&d.containsKey("gt"))&&!(d.containsKey("lte")&&d.containsKey("lt")),"Duplicate bounds");
                BsonValue lo=d.getOrDefault("gte",d.get("gt")),hi=d.getOrDefault("lte",d.get("lt"));
                require(lo!=null||hi!=null,"Missing range bounds");
                String repr=representation(p,lo!=null?lo:hi);
                long l=lo==null?Long.MIN_VALUE:encode(lo,repr),h=hi==null?Long.MAX_VALUE:encode(hi,repr);
                if(d.containsKey("gt")&&l==Long.MAX_VALUE||d.containsKey("lt")&&h==Long.MIN_VALUE)yield new MatchNoDocsQuery();
                yield LongPoint.newRangeQuery(field(repr+"V2",p),d.containsKey("gt")?l+1:l,d.containsKey("lt")?h-1:h);
            }
            default -> throw new IllegalArgumentException("Unsupported operator: "+op);
        };
    }
    private String representation(String path,BsonValue v){
        return v.isDateTime()?"date":str(mapping.option(path,"number"),"representation","double");
    }
    private Query equal(String path,BsonValue v){
        if(v.isDateTime()||v.isNumber()){
            String repr=representation(path,v);
            return LongPoint.newExactQuery(field(repr+"V2",path),encode(v,repr));
        }
        Term term=switch(v.getBsonType()){
            case BOOLEAN -> new Term(field("boolean",path),v.asBoolean().getValue()?"T":"F");
            case NULL -> new Term(field("null",path),"N");
            case OBJECT_ID -> new Term(field("objectId",path),new BytesRef(v.asObjectId().getValue().toByteArray()));
            case BINARY -> new Term(field("uuid",path),v.asBinary().asUuid().toString());
            case STRING -> {
                require(mapping.option(path,"token")!=EMPTY,"String equals needs a token mapping");
                yield new Term(field("token",path),mapping.normalize(path,v.asString().getValue()));
            }
            default -> throw new IllegalArgumentException("Unsupported equals value");
        };
        return new TermQuery(term);
    }
}
