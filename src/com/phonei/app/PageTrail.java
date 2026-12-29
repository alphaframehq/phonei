package com.phonei.app;
import java.util.*;

/** Stable in-app destination history; Home resets navigation, never execution state. */
final class PageTrail {
    static final Set<String> PAGES=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "home","settings","history","appearance","voice","ai","memory","privacy","notifications","approvals","advanced","actions","browser","device","research","automate")));
    private final Deque<String> trail=new ArrayDeque<>();
    String current="home";
    String go(String target){
        if(!PAGES.contains(target))target="home";
        if(target.equals("home"))trail.clear();
        else if(!target.equals(current)){trail.addLast(current);while(trail.size()>12)trail.removeFirst();}
        current=target;return current;
    }
    String back(){
        current=trail.isEmpty()?"home":trail.removeLast();
        if(current.equals("home"))trail.clear();return current;
    }
    ArrayList<String> snapshot(){return new ArrayList<>(trail);}
    String restore(String page,List<String> saved){
        trail.clear();
        if(saved!=null)for(String value:saved)if(PAGES.contains(value)){trail.addLast(value);if(trail.size()>12)trail.removeFirst();}
        current=PAGES.contains(page)?page:"home";if(current.equals("home"))trail.clear();return current;
    }
}
