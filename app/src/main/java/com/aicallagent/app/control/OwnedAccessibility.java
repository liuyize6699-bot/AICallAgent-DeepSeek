package com.aicallagent.app.control;

import java.util.StringJoiner;

/** Changes only this app's component; unrelated accessibility services retain their order and values. */
public final class OwnedAccessibility {
    public static final String FULL="com.aicallagent.app/com.aicallagent.app.CallAccessibilityService";
    public static final String SHORT="com.aicallagent.app/.CallAccessibilityService";
    private OwnedAccessibility(){}
    private static boolean ours(String component){return FULL.equals(component)||SHORT.equals(component);}
    public static boolean contains(String current){
        if(current!=null)for(String component:current.split(":",-1))if(ours(component))return true;
        return false;
    }
    public static String withoutSelf(String current){
        StringJoiner joined=new StringJoiner(":");
        if(current!=null)for(String component:current.split(":",-1))if(!component.isEmpty()&&!ours(component))joined.add(component);
        return joined.toString();
    }
    public static String withSelf(String current){
        if(contains(current))return current;
        return current==null||current.isEmpty()?FULL:current+":"+FULL;
    }
}
