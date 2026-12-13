import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

class CheckManifest {
    static final String A = "http://schemas.android.com/apk/res/android";
    static String attr(Element e, String name) { return e.getAttributeNS(A, name); }
    static boolean has(Element e, String tag, String name, String value) {
        NodeList nodes = e.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++)
            if (attr((Element) nodes.item(i), name).equals(value)) return true;
        return false;
    }
    static Element named(Document d, String tag, String name) {
        NodeList nodes = d.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++) {
            Element e = (Element) nodes.item(i);
            if (attr(e, "name").equals(name)) return e;
        }
        throw new AssertionError("Missing " + name);
    }
    static void require(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }
    public static void main(String[] args) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document d = factory.newDocumentBuilder().parse("app/src/main/AndroidManifest.xml");
        Element activity = named(d, "activity", ".MainActivity");
        boolean bare = false, tel = false;
        NodeList filters = activity.getElementsByTagName("intent-filter");
        for (int i = 0; i < filters.getLength(); i++) {
            Element f = (Element) filters.item(i);
            if (!has(f, "action", "name", "android.intent.action.DIAL") ||
                !has(f, "category", "name", "android.intent.category.DEFAULT")) continue;
            bare |= f.getElementsByTagName("data").getLength() == 0;
            tel |= has(f, "data", "scheme", "tel");
        }
        require(bare && tel, "Both bare and tel ACTION_DIAL filters required");
        require(attr(activity, "exported").equals("true"), "Dial activity not exported");
        Element service = named(d, "service", ".telecom.OpenStudioInCallService");
        require(attr(service, "permission").equals("android.permission.BIND_INCALL_SERVICE"), "Missing service binding permission");
        require(attr(service, "exported").equals("true"), "In-call service not exported");
        require(has(service, "action", "name", "android.telecom.InCallService"), "Missing service intent");
        System.out.println("Manifest dialer eligibility regression passed");
    }
}
