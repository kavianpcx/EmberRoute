package app.emberroute;
import java.util.regex.*;
final class Version {
    private static final Pattern TAG=Pattern.compile("v(\\d{1,8})\\.(\\d{1,8})\\.(\\d{1,8})(?:-alpha\\.(\\d{1,8}))?");
    static boolean newer(String a,String b){
        Matcher x=TAG.matcher(a),y=TAG.matcher(b);
        if(!x.matches()||!y.matches())return false;
        for(int i=1;i<=4;i++){
            int d=Integer.compare(x.group(i)==null?Integer.MAX_VALUE:Integer.parseInt(x.group(i)),y.group(i)==null?Integer.MAX_VALUE:Integer.parseInt(y.group(i)));
            if(d!=0)return d>0;
        }
        return false;
    }
}
